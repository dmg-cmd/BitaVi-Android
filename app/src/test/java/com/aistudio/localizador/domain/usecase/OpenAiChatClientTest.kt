package com.aistudio.localizador.domain.usecase

import android.content.SharedPreferences
import com.aistudio.localizador.data.api.ChatChoice
import com.aistudio.localizador.data.api.ChatCompletionRequest
import com.aistudio.localizador.data.api.ChatCompletionResponse
import com.aistudio.localizador.data.api.ChatMessage
import com.aistudio.localizador.data.api.OpenAiCompatibleApi
import com.aistudio.localizador.data.model.AiProvider
import com.aistudio.localizador.data.model.AiProviderProfile
import com.aistudio.localizador.data.model.AiRuntimeConfig
import com.aistudio.localizador.data.model.AiSettingsSnapshot
import com.aistudio.localizador.data.repository.AiConfigStorage
import com.aistudio.localizador.util.AppConstants
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class OpenAiChatClientTest {

    private lateinit var api: OpenAiCompatibleApi
    private lateinit var client: OpenAiChatClient

    @Before
    fun setUp() {
        api = mockk()
        client = OpenAiChatClient.createForTest(api)
    }

    @Test
    fun `buildChatCompletionsUrl normaliza slash final y evita duplicar ruta`() {
        assertEquals(
            "https://api.x.ai/v1/chat/completions",
            client.buildChatCompletionsUrl("https://api.x.ai/v1")
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            client.buildChatCompletionsUrl("https://api.groq.com/openai/v1/")
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            client.buildChatCompletionsUrl("http://localhost:11434/v1/chat/completions")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `buildChatCompletionsUrl rechaza URL sin esquema`() {
        client.buildChatCompletionsUrl("api.x.ai/v1")
    }

    @Test
    fun `sendChatCompletion envia Bearer token y URL estandar para Grok`() = runTest {
        val urlSlot = slot<String>()
        val authSlot = slot<String>()
        val reqSlot = slot<ChatCompletionRequest>()

        coEvery {
            api.createChatCompletion(capture(urlSlot), capture(authSlot), capture(reqSlot))
        } returns Response.success(
            ChatCompletionResponse(
                choices = listOf(ChatChoice(ChatMessage("assistant", "Informe listo")))
            )
        )

        val config = AiRuntimeConfig(
            provider = AiProvider.GROK,
            baseUrl = "https://api.x.ai/v1",
            apiKey = "  xai-test-key  ",
            model = "grok-3-mini"
        )

        val result = client.sendChatCompletion(config, listOf(ChatMessage("user", "hola")))

        assertTrue(result.isSuccess)
        assertEquals("Informe listo", result.getOrNull())
        assertEquals("https://api.x.ai/v1/chat/completions", urlSlot.captured)
        assertEquals("Bearer xai-test-key", authSlot.captured)
        assertEquals("grok-3-mini", reqSlot.captured.model)
    }

    @Test
    fun `sendChatCompletion permite Custom sin API Key y omite Authorization`() = runTest {
        val capturedAuth = mutableListOf<String?>()
        coEvery {
            api.createChatCompletion(any(), any(), any())
        } answers {
            capturedAuth.add(secondArg())
            Response.success(
                ChatCompletionResponse(
                    choices = listOf(ChatChoice(ChatMessage("assistant", "OK")))
                )
            )
        }

        val config = AiRuntimeConfig(
            provider = AiProvider.CUSTOM,
            baseUrl = "http://localhost:11434/v1",
            apiKey = "",
            model = "llama3.2"
        )

        val result = client.sendChatCompletion(config, listOf(ChatMessage("user", "ping")))

        assertTrue(result.isSuccess)
        assertNull(capturedAuth.single())
    }

    @Test
    fun `sendChatCompletion falla si falta API Key en proveedor en la nube`() = runTest {
        val config = AiRuntimeConfig(
            provider = AiProvider.OPENROUTER,
            baseUrl = AiProvider.OPENROUTER.defaultBaseUrl,
            apiKey = "   ",
            model = AiProvider.OPENROUTER.defaultModel
        )

        val result = client.sendChatCompletion(config, listOf(ChatMessage("user", "hola")))

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AiMissingKeyException)
        coVerify(exactly = 0) { api.createChatCompletion(any(), any(), any()) }
    }

    @Test
    fun `mapea correctamente HTTP 401 402 404 y 429 con detalle JSON`() = runTest {
        val jsonType = "application/json".toMediaType()
        val config = AiRuntimeConfig(
            provider = AiProvider.GROK,
            baseUrl = AiProvider.GROK.defaultBaseUrl,
            apiKey = "xai-key",
            model = "grok-inexistente"
        )

        coEvery { api.createChatCompletion(any(), any(), any()) } returns Response.error(
            401, """{"error":{"message":"Invalid key"}}""".toResponseBody(jsonType)
        )
        val r401 = client.sendChatCompletion(config, listOf(ChatMessage("user", "x")))
        assertTrue(r401.exceptionOrNull() is ApiKeyExpiredException)
        assertTrue(r401.exceptionOrNull()?.message?.contains("401") == true)

        coEvery { api.createChatCompletion(any(), any(), any()) } returns Response.error(
            402, """{"error":{"message":"Insufficient credits"}}""".toResponseBody(jsonType)
        )
        val r402 = client.sendChatCompletion(config, listOf(ChatMessage("user", "x")))
        assertTrue(r402.exceptionOrNull()?.message?.contains("saldo o créditos") == true)
        assertTrue(r402.exceptionOrNull()?.message?.contains("Insufficient credits") == true)

        coEvery { api.createChatCompletion(any(), any(), any()) } returns Response.error(
            429, """{"error":{"message":"Rate limit reached"}}""".toResponseBody(jsonType)
        )
        val r429 = client.sendChatCompletion(config, listOf(ChatMessage("user", "x")))
        assertTrue(r429.exceptionOrNull()?.message?.contains("429") == true)

        coEvery { api.createChatCompletion(any(), any(), any()) } returns Response.error(
            404, """{"error":{"message":"Model not found"}}""".toResponseBody(jsonType)
        )
        val r404 = client.sendChatCompletion(config, listOf(ChatMessage("user", "x")))
        assertTrue(r404.exceptionOrNull()?.message?.contains("grok-inexistente") == true)
        assertTrue(r404.exceptionOrNull()?.message?.contains("404") == true)
    }

    @Test
    fun `testConnection envia max_tokens 16 y devuelve mensaje de exito`() = runTest {
        val reqSlot = slot<ChatCompletionRequest>()
        coEvery { api.createChatCompletion(any(), any(), capture(reqSlot)) } returns Response.success(
            ChatCompletionResponse(
                choices = listOf(ChatChoice(ChatMessage("assistant", "OK")))
            )
        )

        val config = AiRuntimeConfig(
            provider = AiProvider.GEMINI,
            baseUrl = AiProvider.GEMINI.defaultBaseUrl,
            apiKey = "gem-key",
            model = "gemini-2.5-flash"
        )

        val result = client.testConnection(config)

        assertTrue(result.isSuccess)
        assertEquals(16, reqSlot.captured.max_tokens)
        assertTrue(result.getOrNull()?.contains("Conexión exitosa") == true)
    }

    @Test
    fun `AiConfigStorage mantiene claves independientes y migra groq_api_key_v2`() {
        val store = mutableMapOf<String, String?>(
            AppConstants.Preferences.GROQ_API_KEY_KEY to "gsk_legacy_123"
        )
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            store.remove(firstArg())
            editor
        }
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString(any(), any()) } answers {
            store[firstArg()] ?: secondArg()
        }
        every { prefs.edit() } returns editor

        val migrated = AiConfigStorage.load(prefs)
        assertEquals(AiProvider.GROQ, migrated.activeProvider)
        assertEquals("gsk_legacy_123", migrated.profileFor(AiProvider.GROQ).apiKey)
        assertEquals("", migrated.profileFor(AiProvider.GROK).apiKey)

        val updated = AiSettingsSnapshot(
            activeProvider = AiProvider.GROK,
            profiles = migrated.profiles + mapOf(
                AiProvider.GROK to AiProviderProfile(AiProvider.GROK, apiKey = "xai_secret", model = "grok-3"),
                AiProvider.OPENROUTER to AiProviderProfile(AiProvider.OPENROUTER, apiKey = "or_secret", model = "custom/model")
            )
        )
        AiConfigStorage.saveSnapshot(prefs, updated)

        val reloaded = AiConfigStorage.load(prefs)
        assertEquals(AiProvider.GROK, reloaded.activeProvider)
        assertEquals("gsk_legacy_123", reloaded.profileFor(AiProvider.GROQ).apiKey)
        assertEquals("xai_secret", reloaded.profileFor(AiProvider.GROK).apiKey)
        assertEquals("grok-3", reloaded.profileFor(AiProvider.GROK).model)
        assertEquals("or_secret", reloaded.profileFor(AiProvider.OPENROUTER).apiKey)
        assertEquals("custom/model", reloaded.profileFor(AiProvider.OPENROUTER).model)
    }
}
