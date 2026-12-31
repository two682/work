package com.floatquiz.assistant.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.floatquiz.assistant.R
import com.floatquiz.assistant.data.AppConfig
import com.floatquiz.assistant.data.ConfigRepository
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

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Foreground overlay service works regardless; notification visibility is optional.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configRepository = ConfigRepository(this)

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

    private fun setupPresetChips() {
        binding.chipGroupPresets.removeAllViews()
        for (preset in AppConfig.PRESETS) {
            val chip = Chip(this).apply {
                text = preset.label
                isClickable = true
                setOnClickListener {
                    binding.etBaseUrl.setText(preset.baseUrl)
                    binding.etTextModel.setText(preset.textModel)
                    binding.etVisionModel.setText(preset.visionModel)
                    Toast.makeText(
                        this@MainActivity,
                        "已填入 ${preset.label} 预设，请填写 API Key 后保存",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            binding.chipGroupPresets.addView(chip)
        }
    }

    private fun loadConfigToUi() {
        val cfg = configRepository.load()
        binding.etBaseUrl.setText(cfg.baseUrl)
        binding.etApiKey.setText(cfg.apiKey)
        binding.etTextModel.setText(cfg.textModel)
        binding.etVisionModel.setText(cfg.visionModel)
        binding.etSystemPrompt.setText(cfg.systemPrompt)
        binding.switchFilterNoise.isChecked = cfg.filterNoise

        val snappedPercent = (((cfg.overlayAlpha * 100f) / 5f).roundToInt() * 5).coerceIn(45, 100)
        binding.sliderAlpha.value = snappedPercent.toFloat()
        binding.tvAlphaValue.text = "$snappedPercent%"
    }

    private fun readConfigFromUi(): AppConfig {
        return AppConfig(
            baseUrl = binding.etBaseUrl.text?.toString().orEmpty().trim(),
            apiKey = binding.etApiKey.text?.toString().orEmpty().trim(),
            textModel = binding.etTextModel.text?.toString().orEmpty().trim(),
            visionModel = binding.etVisionModel.text?.toString().orEmpty().trim(),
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
            Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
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
