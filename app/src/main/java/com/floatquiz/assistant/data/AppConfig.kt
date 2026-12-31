package com.floatquiz.assistant.data

data class ApiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val textModel: String,
    val visionModel: String
)

data class AppConfig(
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
                label = "智谱(免费)",
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                textModel = "glm-4.7-flash",
                visionModel = "glm-4v-flash"
            ),
            ApiPreset(
                id = "volcengine",
                label = "火山方舟/豆包",
                baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
                textModel = "ep-请替换为方舟DeepSeek接入点ID",
                visionModel = "ep-请替换为豆包视觉接入点ID"
            ),
            ApiPreset(
                id = "modelscope",
                label = "魔搭(每日免费)",
                baseUrl = "https://api-inference.modelscope.cn/v1",
                textModel = "deepseek-ai/DeepSeek-R1",
                visionModel = "Qwen/Qwen2.5-VL-72B-Instruct"
            ),
            ApiPreset(
                id = "siliconflow",
                label = "硅基流动(免费)",
                baseUrl = "https://api.siliconflow.cn/v1",
                textModel = "Qwen/Qwen2.5-7B-Instruct",
                visionModel = "Qwen/Qwen2.5-VL-72B-Instruct"
            ),
            ApiPreset(
                id = "gemini",
                label = "Gemini(免费)",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                textModel = "gemini-2.5-flash",
                visionModel = "gemini-2.5-flash"
            )
        )
    }
}
