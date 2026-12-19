package io.github.jiangyulin1.dsonandr.runtime

import io.github.jiangyulin1.dsonandr.core.model.ModelProfile

data class ModelPreset(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModelId: String,
)

/** OpenAI 兼容模型通道预设目录，供配置窗一键填充。 */
object ModelPresetCatalog {
    val presets: List<ModelPreset> = listOf(
        ModelPreset("deepseek", "DeepSeek 官方", "https://api.deepseek.com", "deepseek-flash"),
        ModelPreset("chatanywhere", "ChatAnywhere (OpenAI 兼容)", "https://api.chatanywhere.tech/v1", "deepseek-v4-pro"),
        ModelPreset("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"),
        ModelPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-chat"),
        ModelPreset("ollama", "本地 / 局域网 Ollama", "http://192.168.1.100:11434/v1", "qwen2.5:7b"),
        ModelPreset("custom", "自定义 OpenAI 兼容端点", "https://api.openai.com/v1", "gpt-4o-mini"),
    )

    fun defaultProfile(): ModelProfile = ModelProfile(
        id = "default-deepseek",
        name = "DeepSeek 官方",
        presetId = "deepseek",
        baseUrl = "https://api.deepseek.com",
        modelId = "deepseek-flash",
        maxContextTurns = 12,
        isActive = true,
    )
}
