package com.sudu.reader.core.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sudu.reader.R
import com.sudu.reader.core.plugin.external.AbiCompatibility
import com.sudu.reader.core.plugin.external.PackageInspectionResult
import com.sudu.reader.core.plugin.external.PluginSignatureVerifier
import com.sudu.reader.core.plugin.external.SignatureStatus
import com.sudu.reader.core.plugin.external.TofuDecision

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginImportConfirmDialog(
    inspection: PackageInspectionResult.ReadyToInstall,
    queueProgress: Pair<Int, Int>? = null,
    onConfirmInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val meta = remember(inspection.manifest) { inspection.manifest.toPluginMetadata() }
    val isUpdate = inspection.existingRecord != null
    val isUnsigned = inspection.signatureStatus !is SignatureStatus.Verified
    val isDowngrade = when (val decision = inspection.tofuDecision) {
        is TofuDecision.AllowedUpdateSameSigner -> decision.isDowngrade
        is TofuDecision.AllowedUpgradeUnsignedToSigned -> decision.isDowngrade
        is TofuDecision.AllowedUpdateUnsigned -> decision.isDowngrade
        else -> false
    }

    var trustedUnsigned by remember(inspection.packageSha256) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val baseTitle = stringResource(
                if (isUpdate) R.string.plugins_update_dialog_title else R.string.plugins_import_dialog_title
            )
            Text(
                text = if (queueProgress != null && queueProgress.second > 1) {
                    "$baseTitle (${queueProgress.first}/${queueProgress.second})"
                } else {
                    baseTitle
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = meta.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${meta.id}  ·  ${meta.author}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val existing = inspection.existingRecord
                Text(
                    text = if (existing != null) {
                        stringResource(
                            R.string.plugins_import_version_update,
                            "v${existing.manifest.version} (${existing.manifest.versionCode})",
                            "v${meta.version} (${inspection.manifest.versionCode})"
                        )
                    } else {
                        "v${meta.version} (${inspection.manifest.versionCode})"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (meta.summary.isNotBlank()) {
                    Text(
                        text = meta.summary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                if (meta.capabilities.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        meta.capabilities.forEach { cap ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = cap,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(
                        R.string.plugins_import_assets_info,
                        inspection.dexEntryNames.size,
                        inspection.assetCount
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isDowngrade) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.plugins_import_downgrade_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // Soft Compose ABI warning
                val compat = inspection.abiCompatibility
                if (compat is AbiCompatibility.ComposeAbiWarning) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.plugins_import_abi_soft_warning,
                                    compat.pluginComposeAbi,
                                    compat.hostComposeAbi
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }

                // Signature / TOFU Trust section
                when (val sig = inspection.signatureStatus) {
                    is SignatureStatus.Verified -> {
                        val shortFp = PluginSignatureVerifier.formatShortFingerprint(sig.signerFingerprint)
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.plugins_import_signed_ok, shortFp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    else -> {
                        val shortSha = PluginSignatureVerifier.formatShortFingerprint(inspection.packageSha256)
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.plugins_import_unsigned_warning, shortSha),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Checkbox(
                                        checked = trustedUnsigned,
                                        onCheckedChange = { trustedUnsigned = it }
                                    )
                                    Text(
                                        text = stringResource(R.string.plugins_import_trust_unsigned_checkbox),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmInstall,
                enabled = !isUnsigned || trustedUnsigned
            ) {
                Text(
                    stringResource(
                        if (isUpdate) R.string.plugins_import_update_btn else R.string.plugins_import_install_btn
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun PluginImportRejectedDialog(
    detail: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(stringResource(R.string.plugins_import_rejected_title)) },
        text = { Text(detail, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
internal fun PluginUninstallDialog(
    pluginName: String,
    onConfirm: (clearData: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var clearData by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plugins_uninstall_title, pluginName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.plugins_uninstall_desc),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = clearData,
                        onCheckedChange = { clearData = it }
                    )
                    Text(
                        text = stringResource(R.string.plugins_uninstall_clear_data),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(clearData) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.plugins_uninstall))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun PluginErrorDetailDialog(
    pluginName: String,
    errorMessage: String,
    errorDetail: String?,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val fullText = buildString {
        append(errorMessage)
        if (!errorDetail.isNullOrBlank()) {
            append("\n\n")
            append(errorDetail)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(R.string.plugins_error_dialog_title)} · $pluginName") },
        text = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
            ) {
                Text(
                    text = fullText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCopy(fullText) }) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = " ${stringResource(R.string.plugins_copy_error)}"
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}
