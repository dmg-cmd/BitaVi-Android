package com.aistudio.localizador.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aistudio.localizador.data.model.AiProvider
import com.aistudio.localizador.data.model.AiRuntimeConfig
import com.aistudio.localizador.data.model.AiSettingsSnapshot
import com.aistudio.localizador.ui.AiConnectionTestState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeyDialog(
    initialSettings: AiSettingsSnapshot,
    connectionTestState: AiConnectionTestState,
    onTestConnection: (AiRuntimeConfig) -> Unit,
    onResetTestState: () -> Unit,
    onSaveSettings: (AiSettingsSnapshot) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedProvider by remember(initialSettings) { mutableStateOf(initialSettings.activeProvider) }
    var draftProfiles by remember(initialSettings) { mutableStateOf(initialSettings.profiles) }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var keyVisible by remember { mutableStateOf(false) }

    val activeProfile = draftProfiles[selectedProvider]
        ?: initialSettings.profileFor(selectedProvider)

    fun updateActiveProfile(transform: (com.aistudio.localizador.data.model.AiProviderProfile) -> com.aistudio.localizador.data.model.AiProviderProfile) {
        val updated = transform(activeProfile)
        draftProfiles = draftProfiles + (selectedProvider to updated)
        if (connectionTestState != AiConnectionTestState.Idle) {
            onResetTestState()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configuración de IA") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Selecciona el proveedor compatible con OpenAI. Cada proveedor guarda su propia API Key y modelo cifrados en el dispositivo.",
                    style = MaterialTheme.typography.bodySmall
                )

                // Selector de proveedor
                ExposedDropdownMenuBox(
                    expanded = providerMenuExpanded,
                    onExpandedChange = { providerMenuExpanded = !providerMenuExpanded }
                ) {
                    OutlinedTextField(
                        value = selectedProvider.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Proveedor") },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = providerMenuExpanded)
                        },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = providerMenuExpanded,
                        onDismissRequest = { providerMenuExpanded = false }
                    ) {
                        AiProvider.entries.forEach { provider ->
                            DropdownMenuItem(
                                text = { Text(provider.displayName) },
                                onClick = {
                                    selectedProvider = provider
                                    providerMenuExpanded = false
                                    keyVisible = false
                                    onResetTestState()
                                }
                            )
                        }
                    }
                }

                // Base URL (solo lectura en predefinidos, editable en Personalizado)
                OutlinedTextField(
                    value = activeProfile.effectiveBaseUrl.ifEmpty {
                        if (selectedProvider == AiProvider.CUSTOM) activeProfile.customBaseUrl else selectedProvider.defaultBaseUrl
                    },
                    onValueChange = { newUrl ->
                        if (selectedProvider == AiProvider.CUSTOM) {
                            updateActiveProfile { it.copy(customBaseUrl = newUrl) }
                        }
                    },
                    readOnly = selectedProvider != AiProvider.CUSTOM,
                    label = { Text("Base URL") },
                    placeholder = { Text("http://localhost:11434/v1") },
                    supportingText = if (selectedProvider == AiProvider.CUSTOM) {
                        { Text("Se usará POST {baseUrl}/chat/completions (HTTP permitido solo en hosts locales).") }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // API Key independiente por proveedor
                OutlinedTextField(
                    value = activeProfile.apiKey,
                    onValueChange = { newKey ->
                        updateActiveProfile { it.copy(apiKey = newKey) }
                    },
                    label = {
                        Text(
                            if (selectedProvider.requiresApiKey) {
                                "API Key (${selectedProvider.displayName})"
                            } else {
                                "API Key (opcional para servidor local)"
                            }
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { keyVisible = !keyVisible }) {
                            Icon(
                                imageVector = if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (keyVisible) "Ocultar clave" else "Mostrar clave"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                // Modelo independiente por proveedor
                OutlinedTextField(
                    value = activeProfile.model,
                    onValueChange = { newModel ->
                        updateActiveProfile { it.copy(model = newModel) }
                    },
                    label = { Text("Modelo") },
                    placeholder = { Text(selectedProvider.defaultModel) },
                    supportingText = { Text("Por defecto: ${selectedProvider.defaultModel}") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                updateActiveProfile { it.copy(model = selectedProvider.defaultModel) }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Restore,
                                contentDescription = "Restaurar modelo por defecto"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                // Botón Probar conexión
                val isTesting = connectionTestState is AiConnectionTestState.Testing
                OutlinedButton(
                    onClick = { onTestConnection(activeProfile.toRuntimeConfig()) },
                    enabled = !isTesting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Probando conexión…")
                    } else {
                        Icon(
                            imageVector = Icons.Default.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Probar conexión")
                    }
                }

                when (connectionTestState) {
                    is AiConnectionTestState.Success -> {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = connectionTestState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    is AiConnectionTestState.Error -> {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = connectionTestState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                    AiConnectionTestState.Idle,
                    AiConnectionTestState.Testing -> Unit
                }

                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSaveSettings(
                        AiSettingsSnapshot(
                            activeProvider = selectedProvider,
                            profiles = draftProfiles
                        )
                    )
                }
            ) {
                Text("Guardar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        }
    )
}
