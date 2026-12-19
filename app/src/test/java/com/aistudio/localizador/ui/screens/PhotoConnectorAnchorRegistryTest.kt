package com.aistudio.localizador.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoConnectorAnchorRegistryTest {

    @Test
    fun `convierte bounds de raiz al espacio local del MapView tras actualizar origen`() {
        val registry = PhotoConnectorAnchorRegistry()
        registry.updateItemBoundsInRoot("waypoint_1", Rect(left = 40f, top = 120f, right = 360f, bottom = 300f))
        registry.updateMapOriginInRoot(Offset(x = 20f, y = 100f))

        val anchor = registry.getAnchorInMap("waypoint_1")
        assertNotNull(anchor)
        assertEquals(340f, anchor!!.x, 0.001f)
        assertEquals(110f, anchor.y, 0.001f)
    }

    @Test
    fun `miniatura completamente visible ancla en borde derecho y centro vertical`() {
        val registry = PhotoConnectorAnchorRegistry()
        registry.updateMapOriginInRoot(Offset.Zero)
        registry.updatePanelViewportInRoot(Rect(left = 16f, top = 16f, right = 336f, bottom = 800f))
        registry.updateItemBoundsInRoot("waypoint_2", Rect(left = 16f, top = 100f, right = 336f, bottom = 280f))

        val anchor = registry.getAnchorInMap("waypoint_2")
        assertNotNull(anchor)
        assertEquals(336f, anchor!!.x, 0.001f)
        assertEquals(190f, anchor.y, 0.001f)
    }

    @Test
    fun `miniatura parcialmente recortada por scroll ancla en el centro de su tramo visible`() {
        val registry = PhotoConnectorAnchorRegistry()
        registry.updateMapOriginInRoot(Offset.Zero)
        registry.updatePanelViewportInRoot(Rect(left = 16f, top = 100f, right = 336f, bottom = 500f))
        // Solo visible de y=100 a y=160
        registry.updateItemBoundsInRoot("favorite_3", Rect(left = 16f, top = 20f, right = 336f, bottom = 160f))

        val anchor = registry.getAnchorInMap("favorite_3")
        assertNotNull(anchor)
        assertEquals(336f, anchor!!.x, 0.001f)
        assertEquals(130f, anchor.y, 0.001f)
    }

    @Test
    fun `miniatura fuera del viewport devuelve null para no dejar linea colgando`() {
        val registry = PhotoConnectorAnchorRegistry()
        registry.updateMapOriginInRoot(Offset.Zero)
        registry.updatePanelViewportInRoot(Rect(left = 16f, top = 100f, right = 336f, bottom = 500f))
        registry.updateItemBoundsInRoot("waypoint_4", Rect(left = 16f, top = 0f, right = 336f, bottom = 100f))

        assertNull(registry.getAnchorInMap("waypoint_4"))
    }

    @Test
    fun `removeItem elimina el ancla inmediatamente`() {
        val registry = PhotoConnectorAnchorRegistry()
        registry.updateItemBoundsInRoot("waypoint_5", Rect(left = 16f, top = 100f, right = 336f, bottom = 280f))

        assertTrue(registry.removeItem("waypoint_5"))
        assertFalse(registry.removeItem("waypoint_5"))
        assertNull(registry.getAnchorInMap("waypoint_5"))
    }
}
