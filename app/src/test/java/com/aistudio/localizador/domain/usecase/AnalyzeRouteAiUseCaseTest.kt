package com.aistudio.localizador.domain.usecase

import com.aistudio.localizador.data.api.ChatChoice
import com.aistudio.localizador.data.api.ChatCompletionResponse
import com.aistudio.localizador.data.api.ChatMessage
import com.aistudio.localizador.data.api.OpenAiCompatibleApi
import com.aistudio.localizador.data.model.AiProvider
import com.aistudio.localizador.data.model.AiRuntimeConfig
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.model.Waypoint
import com.aistudio.localizador.data.repository.RouteRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.net.ConnectException

class AnalyzeRouteAiUseCaseTest {

    private val repository: RouteRepository = mockk()
    private val api: OpenAiCompatibleApi = mockk()
    private lateinit var chatClient: OpenAiChatClient
    private lateinit var useCase: AnalyzeRouteAiUseCase

    @Before
    fun setUp() {
        chatClient = OpenAiChatClient.createForTest(api)
        useCase = AnalyzeRouteAiUseCase(repository, chatClient)
    }

    @Test
    fun `invoke con ruta nula debe retornar Failure`() = runTest {
        coEvery { repository.getRouteById(999) } returns null

        val result = useCase("gsk_test_key", 999)

        assertTrue(result.isFailure)
        assertEquals("Ruta no encontrada", result.exceptionOrNull()?.message)
    }

    @Test
    fun `invoke con proveedor Grok devuelve reporte en exito`() = runTest {
        val route = Route(
            id = 1, name = "Ruta Test", distanceMeters = 5000.0,
            maxSpeed = 3.0f, avgSpeed = 1.5f,
            startTime = 0L, endTime = 3600000L
        )
        coEvery { repository.getRouteById(1) } returns route
        coEvery { repository.getWaypointsSync(1) } returns listOf(
            Waypoint(id = 1, routeId = 1, name = "WP1", description = "", latitude = 0.0, longitude = 0.0)
        )
        coEvery {
            api.createChatCompletion("https://api.x.ai/v1/chat/completions", "Bearer xai-123", any())
        } returns Response.success(
            ChatCompletionResponse(
                choices = listOf(ChatChoice(ChatMessage("assistant", "Análisis técnico OK")))
            )
        )

        val config = AiRuntimeConfig(
            provider = AiProvider.GROK,
            baseUrl = AiProvider.GROK.defaultBaseUrl,
            apiKey = "xai-123",
            model = AiProvider.GROK.defaultModel
        )

        val result = useCase(config, 1)

        assertTrue(result.isSuccess)
        assertEquals("Análisis técnico OK", result.getOrNull())
    }

    @Test
    fun `invoke con ruta existente y error de conexion retorna Failure claro`() = runTest {
        val route = Route(
            id = 1, name = "Ruta Test", distanceMeters = 5000.0,
            maxSpeed = 3.0f, avgSpeed = 1.5f,
            startTime = 0L, endTime = 3600000L
        )
        coEvery { repository.getRouteById(1) } returns route
        coEvery { repository.getWaypointsSync(1) } returns listOf(
            Waypoint(id = 1, routeId = 1, name = "WP1", description = "", latitude = 0.0, longitude = 0.0)
        )
        coEvery {
            api.createChatCompletion(any(), any(), any())
        } throws ConnectException("Connection refused")

        val result = useCase("gsk_test_key", 1)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("No se pudo conectar") == true)
    }
}
