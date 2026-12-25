package com.aistudio.localizador.domain.usecase

import com.aistudio.localizador.data.api.ChatCompletionRequest
import com.aistudio.localizador.data.api.ChatMessage
import com.aistudio.localizador.data.api.OpenAiCompatibleApi
import com.aistudio.localizador.data.api.OpenAiErrorEnvelope
import com.aistudio.localizador.data.api.RetrofitClient
import com.aistudio.localizador.data.model.AiRuntimeConfig
import com.squareup.moshi.Moshi
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

class AiMissingKeyException(message: String) : Exception(message)

/**
 * Cliente HTTP estándar compatible con OpenAI (`POST {baseUrl}/chat/completions`).
 * Gestiona normalización de URL, cabecera Bearer opcional en servidores locales
 * y traducción clara de errores HTTP/red para todos los proveedores.
 */
@Singleton
class OpenAiChatClient private constructor(
    private val api: OpenAiCompatibleApi
) {
    @Inject
    constructor() : this(RetrofitClient.openAiCompatibleApi)

    private val moshi: Moshi = Moshi.Builder().build()
    private val errorAdapter = moshi.adapter(OpenAiErrorEnvelope::class.java)

    fun buildChatCompletionsUrl(rawBaseUrl: String): String {
        val cleaned = rawBaseUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) {
            throw IllegalArgumentException("La Base URL no puede estar vacía.")
        }
        val uri = try {
            URI(cleaned)
        } catch (_: Exception) {
            throw IllegalArgumentException("La Base URL '$cleaned' no es una dirección válida.")
        }
        val scheme = uri.scheme?.lowercase()
        if ((scheme != "http" && scheme != "https") || uri.host.isNullOrBlank()) {
            throw IllegalArgumentException("La Base URL debe empezar por http:// o https:// e incluir un host válido.")
        }
        return if (cleaned.endsWith("/chat/completions", ignoreCase = true)) {
            cleaned
        } else {
            "$cleaned/chat/completions"
        }
    }

    suspend fun sendChatCompletion(
        config: AiRuntimeConfig,
        messages: List<ChatMessage>,
        maxTokens: Int? = null
    ): Result<String> {
        return try {
            val providerName = config.provider.displayName
            val trimmedKey = config.apiKey.trim()
            if (config.provider.requiresApiKey && trimmedKey.isEmpty()) {
                return Result.failure(
                    AiMissingKeyException("Falta configurar la API Key para $providerName.")
                )
            }
            val model = config.model.trim()
            if (model.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("Debes indicar un nombre de modelo para $providerName.")
                )
            }
            val endpointUrl = buildChatCompletionsUrl(config.baseUrl)
            val authHeader = trimmedKey.takeIf { it.isNotEmpty() }?.let { "Bearer $it" }

            val response = api.createChatCompletion(
                endpointUrl = endpointUrl,
                authHeader = authHeader,
                request = ChatCompletionRequest(
                    model = model,
                    messages = messages,
                    max_tokens = maxTokens
                )
            )

            if (response.isSuccessful) {
                val content = response.body()
                    ?.choices
                    ?.firstOrNull()
                    ?.message
                    ?.content
                    ?.trim()
                if (content.isNullOrEmpty()) {
                    Result.failure(Exception("$providerName devolvió una respuesta vacía."))
                } else {
                    Result.success(content)
                }
            } else {
                Result.failure(mapHttpError(config, response.code(), response.errorBody()?.string()))
            }
        } catch (e: ApiKeyExpiredException) {
            Result.failure(e)
        } catch (e: AiMissingKeyException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (_: UnknownHostException) {
            Result.failure(
                Exception("No se pudo resolver el servidor de ${config.provider.displayName}. Verifica tu conexión o la Base URL.")
            )
        } catch (_: ConnectException) {
            Result.failure(
                Exception("No se pudo conectar con ${config.provider.displayName} (${config.baseUrl}).")
            )
        } catch (_: SocketTimeoutException) {
            Result.failure(
                Exception("Tiempo de espera agotado al contactar con ${config.provider.displayName}.")
            )
        } catch (e: IOException) {
            Result.failure(
                Exception("Error de red con ${config.provider.displayName}: ${e.message ?: "sin detalle"}")
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun testConnection(config: AiRuntimeConfig): Result<String> {
        val startMs = System.currentTimeMillis()
        val result = sendChatCompletion(
            config = config,
            messages = listOf(ChatMessage(role = "user", content = "Responde únicamente OK")),
            maxTokens = 16
        )
        return result.map {
            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            "Conexión exitosa con ${config.provider.displayName} (${config.model}) en ${elapsedMs} ms."
        }
    }

    private fun mapHttpError(
        config: AiRuntimeConfig,
        statusCode: Int,
        rawErrorBody: String?
    ): Exception {
        val providerName = config.provider.displayName
        val detail = extractErrorMessage(rawErrorBody)?.let { ": $it" } ?: ""
        return when (statusCode) {
            401 -> ApiKeyExpiredException(
                "API Key inválida o expirada en $providerName (HTTP 401)$detail"
            )
            403 -> ApiKeyExpiredException(
                "Acceso denegado en $providerName (HTTP 403)$detail"
            )
            402 -> Exception(
                "Sin saldo o créditos disponibles en $providerName (HTTP 402)$detail"
            )
            429 -> Exception(
                "Límite de peticiones alcanzado o sin créditos en $providerName (HTTP 429)$detail"
            )
            404 -> Exception(
                "El modelo '${config.model}' o el endpoint no existe en $providerName (HTTP 404)$detail"
            )
            400 -> {
                val mentionsModel = rawErrorBody?.contains("model", ignoreCase = true) == true
                if (mentionsModel) {
                    Exception("El modelo '${config.model}' no es válido o no existe en $providerName (HTTP 400)$detail")
                } else {
                    Exception("Solicitud rechazada por $providerName (HTTP 400)$detail")
                }
            }
            else -> Exception("Error de $providerName (HTTP $statusCode)$detail")
        }
    }

    private fun extractErrorMessage(rawErrorBody: String?): String? {
        if (rawErrorBody.isNullOrBlank()) return null
        val parsed = try {
            errorAdapter.fromJson(rawErrorBody)?.error?.message?.trim()
        } catch (_: Exception) {
            null
        }
        val text = parsed?.takeIf { it.isNotEmpty() } ?: rawErrorBody.trim()
        return text.replace(Regex("\\s+"), " ").take(160)
    }

    companion object {
        fun createForTest(api: OpenAiCompatibleApi): OpenAiChatClient = OpenAiChatClient(api)
    }
}
