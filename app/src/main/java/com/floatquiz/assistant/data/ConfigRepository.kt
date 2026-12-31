package com.floatquiz.assistant.data

import android.content.Context

class ConfigRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppConfig {
        val savedBaseUrl = prefs.getString(KEY_BASE_URL, AppConfig.DEFAULT_BASE_URL)
            ?.trim()
            .orEmpty()
            .ifEmpty { AppConfig.DEFAULT_BASE_URL }
        val savedProviderId = prefs.getString(KEY_PROVIDER_ID, null)
        val resolvedPreset = AppConfig.findPreset(savedProviderId, savedBaseUrl)

        return AppConfig(
            providerId = resolvedPreset.id,
            baseUrl = savedBaseUrl,
            apiKey = prefs.getString(KEY_API_KEY, "")?.trim().orEmpty(),
            textModel = prefs.getString(KEY_TEXT_MODEL, resolvedPreset.defaultTextModel)
                ?.trim()
                .orEmpty()
                .ifEmpty { resolvedPreset.defaultTextModel },
            visionModel = prefs.getString(KEY_VISION_MODEL, resolvedPreset.defaultVisionModel)
                ?.trim()
                .orEmpty()
                .ifEmpty { resolvedPreset.defaultVisionModel },
            systemPrompt = prefs.getString(KEY_SYSTEM_PROMPT, AppConfig.DEFAULT_SYSTEM_PROMPT)
                ?.trim()
                .orEmpty()
                .ifEmpty { AppConfig.DEFAULT_SYSTEM_PROMPT },
            filterNoise = prefs.getBoolean(KEY_FILTER_NOISE, true),
            overlayAlpha = prefs.getFloat(KEY_OVERLAY_ALPHA, 0.94f).coerceIn(0.45f, 1.0f)
        )
    }

    fun save(config: AppConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER_ID, config.providerId.trim())
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_TEXT_MODEL, config.textModel.trim())
            .putString(KEY_VISION_MODEL, config.visionModel.trim())
            .putString(KEY_SYSTEM_PROMPT, config.systemPrompt.trim())
            .putBoolean(KEY_FILTER_NOISE, config.filterNoise)
            .putFloat(KEY_OVERLAY_ALPHA, config.overlayAlpha.coerceIn(0.45f, 1.0f))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "float_quiz_config"
        private const val KEY_PROVIDER_ID = "provider_id"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_TEXT_MODEL = "text_model"
        private const val KEY_VISION_MODEL = "vision_model"
        private const val KEY_SYSTEM_PROMPT = "system_prompt"
        private const val KEY_FILTER_NOISE = "filter_noise"
        private const val KEY_OVERLAY_ALPHA = "overlay_alpha"
    }
}
