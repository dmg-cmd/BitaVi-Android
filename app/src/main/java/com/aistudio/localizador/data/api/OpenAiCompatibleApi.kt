package com.aistudio.localizador.data.api

import com.squareup.moshi.JsonClass
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url

/**
 * Interfaz Retrofit genérica compatible con OpenAI (`POST {baseUrl}/chat/completions`).
 * Permite invocar dinámicamente Grok (xAI), Groq, OpenRouter, Gemini OpenAI-compat
 * y servidores locales personalizados (Ollama / KoboldCpp).
 */
interface OpenAiCompatibleApi {
    @POST
    suspend fun createChatCompletion(
        @Url endpointUrl: String,
        @Header("Authorization") authHeader: String?,
        @Body request: ChatCompletionRequest
    ): Response<ChatCompletionResponse>
}

@JsonClass(generateAdapter = true)
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val max_tokens: Int? = null
)

@JsonClass(generateAdapter = true)
data class ChatMessage(
    val role: String,
    val content: String
)

@JsonClass(generateAdapter = true)
data class ChatCompletionResponse(
    val choices: List<ChatChoice> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ChatChoice(
    val message: ChatMessage? = null
)

@JsonClass(generateAdapter = true)
data class OpenAiErrorEnvelope(
    val error: OpenAiErrorDetail? = null
)

@JsonClass(generateAdapter = true)
data class OpenAiErrorDetail(
    val message: String? = null,
    val type: String? = null,
    val code: String? = null
)
