package com.aistudio.localizador.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.localizador.domain.usecase.RouteColorUseCase

/**
 * Barra compacta de referencia de colores del trazado según rango de velocidad (Km/h).
 * Comparte la misma escala táctica tanto en la ruta en vivo como en rutas guardadas.
 */
@Composable
fun SpeedLegendBar(
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFF1C1B1F).copy(alpha = 0.78f)
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "Velocidad en Km/h",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 1
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_STOPPED_SLOW), etiqueta = "<2")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_WALKING), etiqueta = "2-7")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_BIKING), etiqueta = "7-20")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_DRIVING), etiqueta = "20-60")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_HIGHWAY), etiqueta = "60-100")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_HIGH_SPEED), etiqueta = "100-250")
            ReferenciaVelocidadItem(color = Color(RouteColorUseCase.COLOR_FLIGHT), etiqueta = "✈250+")
        }
    }
}

@Composable
private fun ReferenciaVelocidadItem(
    color: Color,
    etiqueta: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .background(color, CircleShape)
                .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = etiqueta,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.95f),
            maxLines = 1
        )
    }
}
