package com.aistudio.localizador.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RouteColorUseCaseTest {

    private lateinit var useCase: RouteColorUseCase

    @Before
    fun setUp() {
        useCase = RouteColorUseCase()
    }

    @Test
    fun `dado un hex invalido o nulo debe retornar el color por defecto Azul BitaVi`() {
        val result = useCase.sanitizeColorHex("invalido")
        assertEquals("#3498DB", result)
    }

    @Test
    fun `dado un hex valido de 6 digitos debe convertirlo a un entero ARGB correcto`() {
        val colorInt = useCase.parseHexToColorInt("#2ECC71")
        assertEquals(0xFF2ECC71.toInt(), colorInt)
    }

    @Test
    fun `dado un hex valido de 8 digitos ARGB con alfa debe parsearlo con precision de canal`() {
        val colorInt = useCase.parseHexToColorInt("#803498DB")
        assertEquals(0x803498DB.toInt(), colorInt)
    }

    @Test
    fun `speedToGradientColor con velocidad cero debe devolver tono azul`() {
        val color = useCase.speedToGradientColor(speedMps = 0.0f, maxSpeedMps = 10.0f)
        // Azul: componente rojo bajo, azul alto
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Azul debe ser mayor que rojo para velocidad cero", blue > red)
    }

    @Test
    fun `speedToGradientColor con velocidad maxima debe devolver tono rojo`() {
        val color = useCase.speedToGradientColor(speedMps = 10.0f, maxSpeedMps = 10.0f)
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Rojo debe ser mayor que azul para velocidad maxima", red > blue)
    }

    @Test
    fun `speedToGradientColor con delta cero debe devolver tono azul seguro sin division por cero`() {
        val color = useCase.speedToGradientColor(speedMps = 5.0f, minSpeedMps = 5.0f, maxSpeedMps = 5.0f)
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Con delta cero debe caer a azul (reposo)", blue > red)
    }

    @Test
    fun `speedToGradientColor con velocidad media debe producir tono intermedio verde-amarillo`() {
        val color = useCase.speedToGradientColor(speedMps = 5.0f, maxSpeedMps = 10.0f)
        val green = color shr 8 and 0xFF
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Verde debe ser dominante en velocidad media", green >= red || green >= blue)
    }

    @Test
    fun `speedToGradientColor con velocidad negativa debe coercear a 0 y devolver azul`() {
        val color = useCase.speedToGradientColor(speedMps = -5.0f, maxSpeedMps = 10.0f)
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Velocidad negativa debe comportarse como 0 -> azul", blue > red)
    }

    @Test
    fun `speedToGradientColor con velocidad superior al maximo debe coercear a 1 y devolver rojo`() {
        val color = useCase.speedToGradientColor(speedMps = 20.0f, maxSpeedMps = 10.0f)
        val red = color shr 16 and 0xFF
        val blue = color and 0xFF
        assertTrue("Velocidad superior al maximo debe dar rojo", red > blue)
    }

    @Test
    fun `speedToTacticalColor con velocidad menor a 2 kmh debe devolver rojo intenso`() {
        val color = useCase.speedToTacticalColor(0.2f) // 0.72 km/h
        assertEquals(RouteColorUseCase.COLOR_STOPPED_SLOW, color)
    }

    @Test
    fun `speedToTacticalColor en rango caminata 2 a 7 kmh debe devolver verde esmeralda oscuro`() {
        val color = useCase.speedToTacticalColor(1.4f) // 5.04 km/h
        assertEquals(RouteColorUseCase.COLOR_WALKING, color)
    }

    @Test
    fun `speedToTacticalColor en rango bicicleta 7 a 20 kmh debe devolver azul profundo`() {
        val color = useCase.speedToTacticalColor(3.5f) // 12.6 km/h
        assertEquals(RouteColorUseCase.COLOR_BIKING, color)
    }

    @Test
    fun `speedToTacticalColor en rango vehiculo urbano 20 a 60 kmh debe devolver violeta intenso`() {
        val color = useCase.speedToTacticalColor(10.0f) // 36.0 km/h
        assertEquals(RouteColorUseCase.COLOR_DRIVING, color)
        assertEquals(RouteColorUseCase.COLOR_DRIVING, RouteColorUseCase.colorForSpeedKmh(60.0f))
    }

    @Test
    fun `speedToTacticalColor en rango ruta 60 a 100 kmh debe devolver naranja intenso`() {
        val color90 = useCase.speedToTacticalColor(25.0f) // 90.0 km/h
        val color100 = RouteColorUseCase.colorForSpeedKmh(100.0f)
        assertEquals(RouteColorUseCase.COLOR_HIGHWAY, color90)
        assertEquals(RouteColorUseCase.COLOR_HIGHWAY, color100)
    }

    @Test
    fun `speedToTacticalColor en rango alta velocidad 100 a 250 kmh debe devolver magenta profundo`() {
        val color144 = useCase.speedToTacticalColor(40.0f) // 144.0 km/h
        val color248 = useCase.speedToTacticalColor(69.0f) // 248.4 km/h
        assertEquals(RouteColorUseCase.COLOR_HIGH_SPEED, color144)
        assertEquals(RouteColorUseCase.COLOR_HIGH_SPEED, color248)
    }

    @Test
    fun `speedToTacticalColor desde 250 kmh debe devolver turquesa vuelo`() {
        val color250 = useCase.speedToTacticalColor(250.0f / 3.6f)
        val color288 = useCase.speedToTacticalColor(80.0f) // 288.0 km/h
        assertEquals(RouteColorUseCase.COLOR_FLIGHT, color250)
        assertEquals(RouteColorUseCase.COLOR_FLIGHT, color288)
    }
}