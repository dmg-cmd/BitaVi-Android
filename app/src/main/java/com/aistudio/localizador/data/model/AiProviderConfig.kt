package com.aistudio.localizador.data.model

/**
 * Proveedores de IA compatibles con el endpoint estándar OpenAI `POST {baseUrl}/chat/completions`.
 */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean = true
) {
    GROK(
        id = "grok",
        displayName = "Grok (xAI)",
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultModel = "grok-3-mini",
        requiresApiKey = true
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "llama-3.3-70b-versatile",
        requiresApiKey = true
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "meta-llama/llama-3.3-70b-instruct:free",
        requiresApiKey = true
    ),
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini (OpenAI-compat)",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.5-flash",
        requiresApiKey = true
    ),
    CUSTOM(
        id = "custom",
        displayName = "Personalizado",
        defaultBaseUrl = "http://localhost:11434/v1",
        defaultModel = "llama3.2",
        requiresApiKey = false
    );

    companion object {
        fun fromId(id: String?): AiProvider {
            return entries.firstOrNull { it.id == id } ?: GROQ
        }
    }
}

/**
 * Perfil independiente de configuración para cada proveedor de IA.
 */
data class AiProviderProfile(
    val provider: AiProvider,
    val apiKey: String = "",
    val model: String = provider.defaultModel,
    val customBaseUrl: String = if (provider == AiProvider.CUSTOM) provider.defaultBaseUrl else ""
) {
    val effectiveBaseUrl: String
        get() = if (provider == AiProvider.CUSTOM) customBaseUrl.trim() else provider.defaultBaseUrl

    val effectiveModel: String
        get() = model.trim().ifBlank { provider.defaultModel }

    fun toRuntimeConfig(): AiRuntimeConfig {
        return AiRuntimeConfig(
            provider = provider,
            baseUrl = effectiveBaseUrl,
            apiKey = apiKey.trim(),
            model = effectiveModel
        )
    }
}

/**
 * Configuración efectiva usada en una solicitud de red hacia un proveedor de IA.
 */
data class AiRuntimeConfig(
    val provider: AiProvider,
    val baseUrl: String,
    val apiKey: String,
    val model: String
)

/**
 * Instantánea completa de configuración multi-proveedor persistida en el dispositivo.
 */
data class AiSettingsSnapshot(
    val activeProvider: AiProvider = AiProvider.GROQ,
    val profiles: Map<AiProvider, AiProviderProfile> = AiProvider.entries.associateWith { AiProviderProfile(it) }
) {
    fun profileFor(provider: AiProvider): AiProviderProfile {
        return profiles[provider] ?: AiProviderProfile(provider)
    }

    fun activeProfile(): AiProviderProfile = profileFor(activeProvider)
}
