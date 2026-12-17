package com.aistudio.localizador.ui

import com.aistudio.localizador.data.model.LocationPoint
import com.aistudio.localizador.domain.usecase.RouteColorUseCase
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteSegmenterTest {

    private val colorUseCase = RouteColorUseCase()

    @Test
    fun `pares consecutivos menores a 500 metros generan segmentos continuos`() {
        val lat0 = -34.6037
        val lon0 = -58.3816
        val paso100m = 100.0 / 111195.0

        val points = listOf(
            LocationPoint(id = 1, routeId = 1, latitude = lat0, longitude = lon0, altitude = 10.0, speed = 5f, timestamp = 1_000L),
            LocationPoint(id = 2, routeId = 1, latitude = lat0 + paso100m, longitude = lon0, altitude = 10.0, speed = 5f, timestamp = 20_000L),
            LocationPoint(id = 3, routeId = 1, latitude = lat0 + paso100m * 2, longitude = lon0, altitude = 10.0, speed = 5f, timestamp = 40_000L)
        )

        val segments = points.toGradientRouteSegments(colorUseCase)
        assertEquals("Dos pares continuos deben producir 2 segmentos", 2, segments.size)
    }

    @Test
    fun `hueco terrestre superior a 500 metros corta el segmento para evitar linea recta falsa`() {
        val lat0 = -34.6037
        val lon0 = -58.3816
        val paso100m = 100.0 / 111195.0
        val salto800m = 800.0 / 111195.0

        val points = listOf(
            LocationPoint(id = 1, routeId = 1, latitude = lat0, longitude = lon0, altitude = 10.0, speed = 10f, timestamp = 1_000L),
            LocationPoint(id = 2, routeId = 1, latitude = lat0 + paso100m, longitude = lon0, altitude = 10.0, speed = 10f, timestamp = 10_000L),
            LocationPoint(id = 3, routeId = 1, latitude = lat0 + paso100m + salto800m, longitude = lon0, altitude = 10.0, speed = 10f, timestamp = 90_000L),
            LocationPoint(id = 4, routeId = 1, latitude = lat0 + paso100m * 2 + salto800m, longitude = lon0, altitude = 10.0, speed = 10f, timestamp = 100_000L)
        )

        val segments = points.toGradientRouteSegments(colorUseCase)
        assertEquals("Debe omitirse el segmento puente > 500m quedando 2 tramos válidos", 2, segments.size)
    }

    @Test
    fun `en modo vuelo los tramos mayores a 500 metros no se cortan`() {
        val lat0 = -34.6037
        val lon0 = -58.3816
        val salto900m = 900.0 / 111195.0

        val points = listOf(
            LocationPoint(id = 1, routeId = 1, latitude = lat0, longitude = lon0, altitude = 9000.0, speed = 150f, timestamp = 1_000L),
            LocationPoint(id = 2, routeId = 1, latitude = lat0 + salto900m, longitude = lon0, altitude = 9000.0, speed = 150f, timestamp = 7_000L)
        )

        val segments = points.toGradientRouteSegments(colorUseCase)
        assertEquals("En velocidad aeronáutica el tramo > 500m debe mantenerse continuo", 1, segments.size)
    }
}
