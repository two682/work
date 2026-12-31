package com.floatquiz.assistant.data

data class ModelOption(
    val id: String,
    val label: String
)

data class ApiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val textModels: List<ModelOption>,
    val visionModels: List<ModelOption>,
    val allowCustomInput: Boolean = false
) {
    val defaultTextModel: String get() = textModels.first().id
    val defaultVisionModel: String get() = visionModels.first().id
}

data class AppConfig(
    val providerId: String = DEFAULT_PROVIDER_ID,
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val textModel: String = DEFAULT_TEXT_MODEL,
    val visionModel: String = DEFAULT_VISION_MODEL,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val filterNoise: Boolean = true,
    val overlayAlpha: Float = 0.94f
) {
    fun effectiveVisionModel(): String {
        return visionModel.trim().ifEmpty { textModel.trim() }
    }

    companion object {
        const val DEFAULT_PROVIDER_ID = "zhipu"
        const val DEFAULT_BASE_URL = "https://open.bigmodel.cn/api/paas/v4"
        const val DEFAULT_TEXT_MODEL = "glm-4.7-flash"
        const val DEFAULT_VISION_MODEL = "glm-4v-flash"
        const val DEFAULT_SYSTEM_PROMPT =
            "你是一个高效、准确的手机端学习解题助手。用户会给你当前手机屏幕提取到的题目内容（可能混有少量界面按钮文字，请自动忽略无关内容）。\n" +
                "请严格按以下格式作答：\n" +
                "1. 先在第一行明确给出【答案】（选择题直接标明选项字母及内容）。\n" +
                "2. 再用简洁清晰的要点给出【解析】，直击关键步骤与知识点，避免冗余废话。\n" +
                "3. 如果屏幕内容不完整或缺少图片条件，请直接指出缺失部分并提示用户使用「识图」模式。"

        val PRESETS = listOf(
            ApiPreset(
                id = "zhipu",
                label = "智谱(全免费)",
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                textModels = listOf(
                    ModelOption("glm-4.7-flash", "GLM-4.7-Flash · 最新免费推荐"),
                    ModelOption("glm-4-flash", "GLM-4-Flash · 经典稳定免费"),
                    ModelOption("glm-4-flash-250414", "GLM-4-Flash-250414 · 长文本免费")
                ),
                visionModels = listOf(
                    ModelOption("glm-4v-flash", "GLM-4V-Flash · 免费高速识图"),
                    ModelOption("glm-4.1v-thinking-flash", "GLM-4.1V-Thinking · 免费推理识图")
                )
            ),
            ApiPreset(
                id = "modelscope",
                label = "魔搭(每日免费)",
                baseUrl = "https://api-inference.modelscope.cn/v1",
                textModels = listOf(
                    ModelOption("deepseek-ai/DeepSeek-R1", "DeepSeek-R1 · 免费深度推理"),
                    ModelOption("deepseek-ai/DeepSeek-V3", "DeepSeek-V3 · 免费极速全能"),
                    ModelOption("Qwen/Qwen2.5-72B-Instruct", "Qwen2.5-72B · 免费通义大模型")
                ),
                visionModels = listOf(
                    ModelOption("Qwen/Qwen2.5-VL-72B-Instruct", "Qwen2.5-VL-72B · 免费强力识图"),
                    ModelOption("Qwen/Qwen2.5-VL-7B-Instruct", "Qwen2.5-VL-7B · 免费轻量识图")
                )
            ),
            ApiPreset(
                id = "siliconflow",
                label = "硅基流动(免费)",
                baseUrl = "https://api.siliconflow.cn/v1",
                textModels = listOf(
                    ModelOption("Qwen/Qwen2.5-7B-Instruct", "Qwen2.5-7B · 永久免费极速"),
                    ModelOption("THUDM/glm-4-9b-chat", "GLM-4-9B · 永久免费中文稳"),
                    ModelOption("deepseek-ai/DeepSeek-R1-Distill-Qwen-7B", "DeepSeek-R1-7B · 永久免费推理")
                ),
                visionModels = listOf(
                    ModelOption("Qwen/Qwen2.5-VL-7B-Instruct", "Qwen2.5-VL-7B · 轻量识图"),
                    ModelOption("Qwen/Qwen2.5-VL-72B-Instruct", "Qwen2.5-VL-72B · 高精度识图")
                )
            ),
            ApiPreset(
                id = "gemini",
                label = "Gemini(免费)",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                textModels = listOf(
                    ModelOption("gemini-2.5-flash", "Gemini 2.5 Flash · 免费主力推荐"),
                    ModelOption("gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite · 免费极速")
                ),
                visionModels = listOf(
                    ModelOption("gemini-2.5-flash", "Gemini 2.5 Flash · 免费多模态识图"),
                    ModelOption("gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite · 免费轻量识图")
                )
            ),
            ApiPreset(
                id = "volcengine",
                label = "火山方舟/豆包",
                baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
                textModels = listOf(
                    ModelOption("deepseek-r1-250528", "DeepSeek-R1 · 方舟免费体验"),
                    ModelOption("deepseek-v3-250324", "DeepSeek-V3 · 方舟高速体验"),
                    ModelOption("doubao-1-5-pro-32k-250115", "豆包 1.5 Pro · 方舟免费体验")
                ),
                visionModels = listOf(
                    ModelOption("doubao-1-5-vision-pro-32k-250115", "豆包 1.5 视觉 Pro · 识图体验")
                ),
                allowCustomInput = true
            )
        )

        fun findPreset(providerId: String?, baseUrl: String? = null): ApiPreset {
            if (!providerId.isNullOrBlank()) {
                PRESETS.firstOrNull { it.id == providerId }?.let { return it }
            }
            if (!baseUrl.isNullOrBlank()) {
                val cleaned = baseUrl.trim().trimEnd('/')
                PRESETS.firstOrNull { it.baseUrl.trimEnd('/') == cleaned }?.let { return it }
            }
            return PRESETS.first()
        }
    }
}
