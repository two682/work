package com.floatquiz.assistant.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.floatquiz.assistant.R
import com.floatquiz.assistant.data.ApiPreset
import com.floatquiz.assistant.data.AppConfig
import com.floatquiz.assistant.data.ConfigRepository
import com.floatquiz.assistant.data.ModelOption
import com.floatquiz.assistant.databinding.ActivityMainBinding
import com.floatquiz.assistant.network.AiApiClient
import com.floatquiz.assistant.service.FloatingOverlayService
import com.floatquiz.assistant.service.QuizAccessibilityService
import com.google.android.material.chip.Chip
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var configRepository: ConfigRepository
    private val apiClient = AiApiClient()

    private var activePreset: ApiPreset = AppConfig.PRESETS.first()
    private var selectedTextModelId: String = AppConfig.DEFAULT_TEXT_MODEL
    private var selectedVisionModelId: String = AppConfig.DEFAULT_VISION_MODEL
    private var isAdvancedExpanded: Boolean = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Foreground overlay service works regardless; notification visibility is optional.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdgeInsets()
        configRepository = ConfigRepository(this)

        setupDropdownPopups()
        setupPresetChips()
        loadConfigToUi()
        setupListeners()
        observeServiceStates()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionUi()
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTop = binding.contentContainer.paddingTop
        val baseBottom = binding.contentContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft,
                baseTop + bars.top,
                view.paddingRight,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupDropdownPopups() {
        binding.dropdownTextModel.setDropDownBackgroundResource(R.drawable.bg_dropdown_popup)
        binding.dropdownVisionModel.setDropDownBackgroundResource(R.drawable.bg_dropdown_popup)
    }

    private fun setupPresetChips() {
        binding.chipGroupPresets.removeAllViews()
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val bgColors = ColorStateList(
            states,
            intArrayOf(
                ContextCompat.getColor(this, R.color.chip_bg_checked),
                ContextCompat.getColor(this, R.color.chip_bg)
            )
        )
        val strokeColors = ColorStateList(
            states,
            intArrayOf(
                ContextCompat.getColor(this, R.color.primary),
                ContextCompat.getColor(this, R.color.input_stroke)
            )
        )

        for (preset in AppConfig.PRESETS) {
            val chip = Chip(this).apply {
                id = View.generateViewId()
                tag = preset.id
                text = preset.label
                isCheckable = true
                isClickable = true
                isCheckedIconVisible = false
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                chipBackgroundColor = bgColors
                chipStrokeColor = strokeColors
                chipStrokeWidth = resources.displayMetrics.density * 1f
                setOnClickListener {
                    selectPreset(preset, resetModelsToDefault = true, showToast = true)
                }
            }
            binding.chipGroupPresets.addView(chip)
        }
    }

    private fun selectPreset(
        preset: ApiPreset,
        resetModelsToDefault: Boolean,
        showToast: Boolean
    ) {
        activePreset = preset
        binding.etBaseUrl.setText(preset.baseUrl)

        // Check corresponding chip
        for (i in 0 until binding.chipGroupPresets.childCount) {
            val child = binding.chipGroupPresets.getChildAt(i) as? Chip ?: continue
            if (child.tag == preset.id && !child.isChecked) {
                child.isChecked = true
            }
        }

        val textModelToSelect = if (resetModelsToDefault) {
            preset.defaultTextModel
        } else {
            selectedTextModelId.ifBlank { preset.defaultTextModel }
        }
        val visionModelToSelect = if (resetModelsToDefault) {
            preset.defaultVisionModel
        } else {
            selectedVisionModelId.ifBlank { preset.defaultVisionModel }
        }

        bindModelDropdown(
            options = preset.textModels,
            currentModelId = textModelToSelect,
            allowCustomInput = preset.allowCustomInput,
            isVision = false
        )
        bindModelDropdown(
            options = preset.visionModels,
            currentModelId = visionModelToSelect,
            allowCustomInput = preset.allowCustomInput,
            isVision = true
        )

        if (preset.allowCustomInput) {
            binding.tvProviderHint.visibility = View.VISIBLE
            binding.tvProviderHint.text = "提示：火山方舟支持直接选上方体验模型，或直接把接入点 ID（ep-xxx）粘贴到模型框里。"
        } else {
            binding.tvProviderHint.visibility = View.GONE
        }

        if (showToast) {
            Toast.makeText(
                this,
                "已切换至 ${preset.label}，可直接下拉切换免费模型",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun bindModelDropdown(
        options: List<ModelOption>,
        currentModelId: String,
        allowCustomInput: Boolean,
        isVision: Boolean
    ) {
        val dropdown = if (isVision) binding.dropdownVisionModel else binding.dropdownTextModel
        val labels = options.map { it.label }
        val adapter = ArrayAdapter(this, R.layout.item_model_dropdown, labels)
        dropdown.setAdapter(adapter)

        if (allowCustomInput) {
            dropdown.inputType = InputType.TYPE_CLASS_TEXT
            dropdown.isCursorVisible = true
        } else {
            dropdown.inputType = InputType.TYPE_NULL
            dropdown.isCursorVisible = false
        }

        val matched = options.firstOrNull { it.id == currentModelId }
        if (matched != null) {
            if (isVision) selectedVisionModelId = matched.id else selectedTextModelId = matched.id
            dropdown.setText(matched.label, false)
        } else if (allowCustomInput && currentModelId.isNotBlank()) {
            if (isVision) selectedVisionModelId = currentModelId else selectedTextModelId = currentModelId
            dropdown.setText(currentModelId, false)
        } else {
            val fallback = options.first()
            if (isVision) selectedVisionModelId = fallback.id else selectedTextModelId = fallback.id
            dropdown.setText(fallback.label, false)
        }

        dropdown.setOnItemClickListener { _, _, position, _ ->
            val picked = options.getOrNull(position) ?: return@setOnItemClickListener
            if (isVision) {
                selectedVisionModelId = picked.id
            } else {
                selectedTextModelId = picked.id
            }
            dropdown.setText(picked.label, false)
        }
    }

    private fun loadConfigToUi() {
        val cfg = configRepository.load()
        selectedTextModelId = cfg.textModel
        selectedVisionModelId = cfg.visionModel

        val preset = AppConfig.findPreset(cfg.providerId, cfg.baseUrl)
        selectPreset(preset, resetModelsToDefault = false, showToast = false)

        // Preserve any custom Base URL if user modified it in Advanced settings
        binding.etBaseUrl.setText(cfg.baseUrl)
        binding.etApiKey.setText(cfg.apiKey)
        binding.etSystemPrompt.setText(cfg.systemPrompt)
        binding.switchFilterNoise.isChecked = cfg.filterNoise

        val snappedPercent = (((cfg.overlayAlpha * 100f) / 5f).roundToInt() * 5).coerceIn(45, 100)
        binding.sliderAlpha.value = snappedPercent.toFloat()
        binding.tvAlphaValue.text = "$snappedPercent%"
    }

    private fun resolveSelectedModelId(
        options: List<ModelOption>,
        displayedText: String,
        fallbackId: String
    ): String {
        val trimmed = displayedText.trim()
        options.firstOrNull { it.label == trimmed }?.let { return it.id }
        if (activePreset.allowCustomInput && trimmed.isNotEmpty()) {
            return trimmed
        }
        return fallbackId.ifBlank { options.first().id }
    }

    private fun readConfigFromUi(): AppConfig {
        val textModel = resolveSelectedModelId(
            options = activePreset.textModels,
            displayedText = binding.dropdownTextModel.text?.toString().orEmpty(),
            fallbackId = selectedTextModelId
        )
        val visionModel = resolveSelectedModelId(
            options = activePreset.visionModels,
            displayedText = binding.dropdownVisionModel.text?.toString().orEmpty(),
            fallbackId = selectedVisionModelId
        )

        return AppConfig(
            providerId = activePreset.id,
            baseUrl = binding.etBaseUrl.text?.toString().orEmpty().trim()
                .ifEmpty { activePreset.baseUrl },
            apiKey = binding.etApiKey.text?.toString().orEmpty().trim(),
            textModel = textModel,
            visionModel = visionModel,
            systemPrompt = binding.etSystemPrompt.text?.toString().orEmpty().trim()
                .ifEmpty { AppConfig.DEFAULT_SYSTEM_PROMPT },
            filterNoise = binding.switchFilterNoise.isChecked,
            overlayAlpha = binding.sliderAlpha.value / 100f
        )
    }

    private fun setupListeners() {
        binding.btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnGrantAccessibility.setOnClickListener {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
            Toast.makeText(
                this,
                "请在列表中找到「${getString(R.string.accessibility_service_label)}」并开启",
                Toast.LENGTH_LONG
            ).show()
        }

        binding.btnToggleAdvanced.setOnClickListener {
            isAdvancedExpanded = !isAdvancedExpanded
            binding.advancedContainer.visibility = if (isAdvancedExpanded) View.VISIBLE else View.GONE
            binding.btnToggleAdvanced.text = if (isAdvancedExpanded) {
                "收起高级设置（接口地址 / 自定义提示词）▴"
            } else {
                "展开高级设置（接口地址 / 自定义提示词）▾"
            }
        }

        binding.btnToggleOverlay.setOnClickListener {
            if (FloatingOverlayService.isRunning.value) {
                FloatingOverlayService.stop(this)
                return@setOnClickListener
            }

            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先开启「悬浮窗显示权限」", Toast.LENGTH_SHORT).show()
                binding.btnGrantOverlay.performClick()
                return@setOnClickListener
            }

            val cfg = readConfigFromUi()
            configRepository.save(cfg)

            if (cfg.apiKey.isBlank()) {
                Toast.makeText(this, "提示：API Key 尚未填写，记得保存后再解题", Toast.LENGTH_LONG).show()
            }
            if (!QuizAccessibilityService.isConnected.value) {
                Toast.makeText(this, "提示：无障碍服务尚未开启，请先去系统设置中打开", Toast.LENGTH_LONG).show()
            }

            FloatingOverlayService.start(this)
        }

        binding.btnSaveConfig.setOnClickListener {
            val cfg = readConfigFromUi()
            configRepository.save(cfg)
            FloatingOverlayService.refreshConfig(this)
            Toast.makeText(this, "配置已保存（${cfg.textModel}）", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestApi.setOnClickListener {
            val cfg = readConfigFromUi()
            configRepository.save(cfg)
            binding.tvTestResult.visibility = View.VISIBLE
            binding.tvTestResult.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            binding.tvTestResult.text = "正在测试连接 ${cfg.textModel} ..."
            binding.btnTestApi.isEnabled = false

            lifecycleScope.launch {
                val result = apiClient.testConnection(cfg)
                binding.btnTestApi.isEnabled = true
                result.onSuccess { reply ->
                    binding.tvTestResult.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_ok))
                    binding.tvTestResult.text = "连接成功：$reply"
                }.onFailure { err ->
                    binding.tvTestResult.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_error))
                    binding.tvTestResult.text = "连接失败：${err.message}"
                }
            }
        }

        binding.sliderAlpha.addOnChangeListener { _, value, _ ->
            val percent = value.roundToInt()
            binding.tvAlphaValue.text = "$percent%"
            val current = configRepository.load()
            configRepository.save(current.copy(overlayAlpha = percent / 100f))
            FloatingOverlayService.refreshConfig(this)
        }

        binding.switchFilterNoise.setOnCheckedChangeListener { _, isChecked ->
            val current = configRepository.load()
            configRepository.save(current.copy(filterNoise = isChecked))
        }
    }

    private fun observeServiceStates() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    QuizAccessibilityService.isConnected.collect {
                        refreshPermissionUi()
                    }
                }
                launch {
                    FloatingOverlayService.isRunning.collect { running ->
                        binding.btnToggleOverlay.text = if (running) "关闭悬浮窗" else "启动悬浮窗"
                    }
                }
            }
        }
    }

    private fun refreshPermissionUi() {
        val overlayGranted = Settings.canDrawOverlays(this)
        if (overlayGranted) {
            binding.tvOverlayPermissionStatus.text = "已开启"
            binding.tvOverlayPermissionStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            binding.btnGrantOverlay.text = "已授权"
        } else {
            binding.tvOverlayPermissionStatus.text = "未开启（悬浮窗必需）"
            binding.tvOverlayPermissionStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            binding.btnGrantOverlay.text = "去开启"
        }

        val accessibilityConnected = QuizAccessibilityService.isConnected.value
        if (accessibilityConnected) {
            binding.tvAccessibilityStatus.text = "已连接（可随时读屏）"
            binding.tvAccessibilityStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            binding.btnGrantAccessibility.text = "设置"
        } else {
            binding.tvAccessibilityStatus.text = "未开启（读字/识图必需）"
            binding.tvAccessibilityStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            binding.btnGrantAccessibility.text = "去开启"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
