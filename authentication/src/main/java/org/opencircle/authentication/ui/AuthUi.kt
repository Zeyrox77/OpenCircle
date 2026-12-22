package org.opencircle.authentication.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.opencircle.core.model.ProviderMode

@Composable
fun PrivacyConsentDialog(
    onAcceptDemo: () -> Unit,
    onAcceptAndConfigure: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Outlined.Shield, contentDescription = null) },
        title = { Text("Welcome to OpenCircle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "OpenCircle is an independent, open-source Android client with zero ads, zero trackers, and strict local privacy.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "• Credentials are encrypted using Android Keystore (AES-256-GCM).\n" +
                        "• Location history and custom places are stored solely on your device.\n" +
                        "• Life360 has no official public API. Demo Mode runs locally with simulated data so you can explore every feature immediately.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Only connect accounts and location data you are explicitly authorized to access.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        confirmButton = {
            Button(onClick = onAcceptDemo) {
                Text("Start in Demo Mode")
            }
        },
        dismissButton = {
            TextButton(onClick = onAcceptAndConfigure) {
                Text("Configure Provider")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionSetupSheet(
    currentMode: ProviderMode,
    currentCustomUrl: String,
    maskedLife360Preview: String?,
    maskedCustomPreview: String?,
    onDismiss: () -> Unit,
    onSelectDemo: () -> Unit,
    onSaveLife360Token: (String) -> Unit,
    onSaveCustomEndpoint: (String, String) -> Unit,
    onClearTokens: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedMode by remember { mutableStateOf(currentMode) }
    var life360Token by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf(currentCustomUrl.ifBlank { "https://" }) }
    var customToken by remember { mutableStateOf("") }
    var revealToken by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Data Source & Authentication",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedMode == ProviderMode.DEMO,
                    onClick = {
                        selectedMode = ProviderMode.DEMO
                        validationError = null
                    },
                    label = { Text("Demo") },
                    leadingIcon = { Icon(Icons.Outlined.Science, contentDescription = null) }
                )
                FilterChip(
                    selected = selectedMode == ProviderMode.LIFE360_TOKEN,
                    onClick = {
                        selectedMode = ProviderMode.LIFE360_TOKEN
                        validationError = null
                    },
                    label = { Text("Life360 Token") },
                    leadingIcon = { Icon(Icons.Outlined.Key, contentDescription = null) }
                )
                FilterChip(
                    selected = selectedMode == ProviderMode.CUSTOM_ENDPOINT,
                    onClick = {
                        selectedMode = ProviderMode.CUSTOM_ENDPOINT
                        validationError = null
                    },
                    label = { Text("Custom") },
                    leadingIcon = { Icon(Icons.Outlined.CloudOff, contentDescription = null) }
                )
            }

            when (selectedMode) {
                ProviderMode.DEMO -> {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "Simulated Local Provider",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Runs entirely on-device with realistic circles, members, places, geofence events, battery telemetry, and 48h history. Zero network calls are made to Life360.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Button(
                        onClick = {
                            onSelectDemo()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Use Demo Mode")
                    }
                }

                ProviderMode.LIFE360_TOKEN -> {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Outlined.Info, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Experimental: Life360 has no public API and uses Cloudflare WAF bot protection that may return HTTP 403. OpenCircle never extracts credentials or bypasses security controls. Provide only your own authorized Bearer token.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (maskedLife360Preview != null) {
                        Text(
                            "Stored token: $maskedLife360Preview (AES-256-GCM Keystore)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedTextField(
                        value = life360Token,
                        onValueChange = {
                            life360Token = it
                            validationError = null
                        },
                        label = { Text("Authorized Bearer Token") },
                        placeholder = { Text("Paste access_token here") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { revealToken = !revealToken }) {
                                Icon(
                                    if (revealToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle visibility"
                                )
                            }
                        },
                        visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    validationError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            if (life360Token.isBlank() && maskedLife360Preview == null) {
                                validationError = "Please enter a non-empty Bearer token."
                            } else {
                                if (life360Token.isNotBlank()) onSaveLife360Token(life360Token)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Encrypted & Activate")
                    }
                }

                ProviderMode.CUSTOM_ENDPOINT -> {
                    Text(
                        "Connect to a self-hosted or authorized HTTPS bridge implementing the Life360 v3 REST JSON schema.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = {
                            customUrl = it
                            validationError = null
                        },
                        label = { Text("HTTPS Base URL") },
                        placeholder = { Text("https://bridge.example.org/") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (maskedCustomPreview != null) {
                        Text(
                            "Stored token: $maskedCustomPreview",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedTextField(
                        value = customToken,
                        onValueChange = { customToken = it },
                        label = { Text("Optional Bearer Token") },
                        singleLine = true,
                        visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { revealToken = !revealToken }) {
                                Icon(
                                    if (revealToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "Toggle visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    validationError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            if (!customUrl.trim().startsWith("https://")) {
                                validationError = "Only HTTPS URLs are permitted for security."
                            } else {
                                onSaveCustomEndpoint(customUrl, customToken)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Custom Endpoint")
                    }
                }
            }

            if (maskedLife360Preview != null || maskedCustomPreview != null) {
                OutlinedButton(
                    onClick = {
                        onClearTokens()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Wipe Stored Tokens & Return to Demo")
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}
