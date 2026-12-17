package com.aistudio.localizador.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.localizador.domain.usecase.RouteColorUseCase

data class SpeedColorLegendEntry(
    val colorInt: Int,
    val rangeLabel: String,
    val meaning: String
)

val SPEED_COLOR_LEGEND_ENTRIES: List<SpeedColorLegendEntry> = listOf(
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_STOPPED_SLOW, "<2", "Detenido / Paso muy lento"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_WALKING, "2-7", "Caminata"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_BIKING, "7-20", "Bicicleta / Urbano lento"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_DRIVING, "20-60", "Vehículo urbano"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_HIGHWAY, "60-100", "Ruta / Carretera"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_HIGH_SPEED, "100-250", "Autopista rápida / Tren"),
    SpeedColorLegendEntry(RouteColorUseCase.COLOR_FLIGHT, "✈250+", "Vuelo (Modo aeronáutico)")
)

/**
 * Barra compacta de referencia de colores del trazado según rango de velocidad (Km/h).
 * Comparte la misma escala táctica tanto en la ruta en vivo como en rutas guardadas.
 */
@Composable
fun SpeedLegendBar(
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0xFF1C1B1F).copy(alpha = 0.78f)
) {
    var showHelpDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor, RoundedCornerShape(8.dp))
            .clickable { showHelpDialog = true }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Velocidad en Km/h",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.88f),
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = "Ver significado de los colores de velocidad",
                tint = Color.White.copy(alpha = 0.78f),
                modifier = Modifier.size(12.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SPEED_COLOR_LEGEND_ENTRIES.take(4).forEach { entry ->
                ReferenciaVelocidadItem(color = Color(entry.colorInt), etiqueta = entry.rangeLabel)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SPEED_COLOR_LEGEND_ENTRIES.drop(4).forEach { entry ->
                ReferenciaVelocidadItem(color = Color(entry.colorInt), etiqueta = entry.rangeLabel)
            }
        }
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = {
                Text(
                    text = "Colores de Velocidad (Km/h)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SPEED_COLOR_LEGEND_ENTRIES.forEach { entry ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .background(Color(entry.colorInt), CircleShape)
                                    .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            )
                            Text(
                                text = entry.rangeLabel,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(56.dp)
                            )
                            Text(
                                text = entry.meaning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("Entendido")
                }
            }
        )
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
