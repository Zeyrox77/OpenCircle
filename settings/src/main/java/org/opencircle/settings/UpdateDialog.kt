package org.opencircle.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.opencircle.core.model.AppUpdateInfo
import org.opencircle.core.model.UpdateDownloadState
import org.opencircle.core.update.SemVerComparator
import java.io.File

@Composable
fun UpdateAvailableDialog(
    currentVersion: String,
    update: AppUpdateInfo,
    downloadState: UpdateDownloadState,
    canInstallPackages: () -> Boolean,
    onStartDownload: () -> Unit,
    onCreateInstallIntent: (File) -> Intent,
    onCreateUnknownSourcesIntent: () -> Intent,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var autoInstallTriggeredForPath by remember { mutableStateOf<String?>(null) }

    val launchInstaller: (File) -> Unit = { file ->
        runCatching { context.startActivity(onCreateInstallIntent(file)) }
            .onFailure {
                Toast.makeText(context, "Could not launch package installer.", Toast.LENGTH_SHORT).show()
            }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val ready = downloadState as? UpdateDownloadState.ReadyToInstall
        if (ready != null && canInstallPackages()) {
            launchInstaller(File(ready.apkFilePath))
        }
    }

    val triggerInstallFlow: (String) -> Unit = { path ->
        if (canInstallPackages()) {
            launchInstaller(File(path))
        } else {
            runCatching { unknownSourcesLauncher.launch(onCreateUnknownSourcesIntent()) }
                .onFailure {
                    Toast.makeText(
                        context,
                        "Allow installing unknown apps for OpenCircle in Android Settings.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    LaunchedEffect(downloadState) {
        val ready = downloadState as? UpdateDownloadState.ReadyToInstall ?: return@LaunchedEffect
        if (autoInstallTriggeredForPath != ready.apkFilePath && canInstallPackages()) {
            autoInstallTriggeredForPath = ready.apkFilePath
            launchInstaller(File(ready.apkFilePath))
        }
    }

    val sizeLabel = SemVerComparator.formatFileSize(update.apkSizeBytes)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Update Available") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    buildString {
                        append("v${SemVerComparator.normalizeVersion(currentVersion)} → ${update.tagName}")
                        if (sizeLabel.isNotBlank()) append(" • $sizeLabel")
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )

                Text(
                    text = update.releaseNotes.ifBlank { "Bug fixes and improvements." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (downloadState) {
                    UpdateDownloadState.Idle -> Unit
                    is UpdateDownloadState.Downloading -> {
                        val progress = if (downloadState.totalBytes > 0L) {
                            (downloadState.bytesRead.toFloat() / downloadState.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else null
                        if (progress != null) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            val pct = (progress * 100f).toInt()
                            Text(
                                "Downloading… ${SemVerComparator.formatFileSize(downloadState.bytesRead)} / ${SemVerComparator.formatFileSize(downloadState.totalBytes)} ($pct%)",
                                style = MaterialTheme.typography.labelSmall
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                "Downloading… ${SemVerComparator.formatFileSize(downloadState.bytesRead)}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    UpdateDownloadState.VerifyingChecksum -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Verifying SHA-256 checksum…", style = MaterialTheme.typography.labelSmall)
                    }
                    is UpdateDownloadState.ReadyToInstall -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (downloadState.sha256Verified) "Ready to install • SHA-256 verified"
                                else "Ready to install",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (!canInstallPackages()) {
                            Text(
                                "Tap Install Now and enable \"Allow from this source\" so Android can install the update.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is UpdateDownloadState.Failed -> {
                        Text(
                            downloadState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Text(
                    "Note: If Android reports a signing conflict with an older CI build, uninstall the previous build first or download from GitHub.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )

                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                        }.onFailure {
                            Toast.makeText(context, "Could not open browser.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Open on GitHub")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Later")
            }
        },
        confirmButton = {
            when (downloadState) {
                UpdateDownloadState.Idle -> {
                    Button(onClick = onStartDownload) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download & Install")
                    }
                }
                is UpdateDownloadState.Downloading, UpdateDownloadState.VerifyingChecksum -> {
                    OutlinedButton(enabled = false, onClick = {}) {
                        Text("Preparing…")
                    }
                }
                is UpdateDownloadState.ReadyToInstall -> {
                    Button(onClick = { triggerInstallFlow(downloadState.apkFilePath) }) {
                        Text("Install Now")
                    }
                }
                is UpdateDownloadState.Failed -> {
                    Button(onClick = onStartDownload) {
                        Text("Retry")
                    }
                }
            }
        }
    )
}
