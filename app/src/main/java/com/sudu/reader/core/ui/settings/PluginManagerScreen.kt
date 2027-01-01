package com.sudu.reader.core.ui.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.BuildConfig
import com.sudu.reader.R
import com.sudu.reader.SuDuApplication
import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.core.plugin.ManagedPluginEntry
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.plugin.PluginPreferences
import com.sudu.reader.core.plugin.PluginRuntimeState
import com.sudu.reader.core.plugin.PluginSourceKind
import com.sudu.reader.core.plugin.external.AbiCompatibility
import com.sudu.reader.core.plugin.external.BootCrashGuard
import com.sudu.reader.core.plugin.external.ExternalPluginInstaller
import com.sudu.reader.core.plugin.external.ExternalPluginRegistry
import com.sudu.reader.core.plugin.external.InstalledExternalPlugin
import com.sudu.reader.core.plugin.external.PackageInspectionResult
import com.sudu.reader.core.plugin.external.PluginSignatureVerifier
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PluginManagerScreen(
    pluginHost: PluginHost,
    pluginPreferences: PluginPreferences,
    externalPluginRegistry: ExternalPluginRegistry,
    externalPluginInstaller: ExternalPluginInstaller,
    bootCrashGuard: BootCrashGuard,
    pluginKvDao: PluginKvDao,
    pendingImportUri: Uri? = null,
    onConsumePendingImportUri: () -> Unit = {},
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val installedExternal by externalPluginRegistry.plugins.collectAsState()
    val bootedEntriesById = remember(pluginHost) {
        pluginHost.allEntries.associateBy { it.id }
    }
    val bootedExternalHashes = remember(pluginHost) {
        pluginHost.allEntries
            .filter { it.source == PluginSourceKind.EXTERNAL }
            .associate { it.id to it.externalRecord?.packageSha256 }
    }

    // Merge booted external runtime state with live installed registry so installs/updates/uninstalls show immediately.
    val externalItems = remember(installedExternal, bootedEntriesById) {
        installedExternal.map { record ->
            val booted = bootedEntriesById[record.manifest.id]
            val sameBuildLoaded = booted?.externalRecord?.packageSha256 == record.packageSha256
            if (booted != null && sameBuildLoaded) {
                booted
            } else {
                val compat = record.manifest.checkCompatibility()
                ManagedPluginEntry(
                    id = record.manifest.id,
                    metadata = record.manifest.toPluginMetadata(),
                    source = PluginSourceKind.EXTERNAL,
                    runtimeState = if (compat.isLoadable) {
                        PluginRuntimeState.DISABLED
                    } else {
                        PluginRuntimeState.INCOMPATIBLE
                    },
                    plugin = null,
                    externalRecord = record,
                    compatibility = compat
                )
            }
        }
    }

    val builtInItems = remember(pluginHost) {
        pluginHost.allEntries.filter { it.source == PluginSourceKind.BUILT_IN }
    }

    val defaultsById = remember(pluginHost, installedExternal) {
        linkedMapOf<String, Boolean>().apply {
            pluginHost.catalog.forEach { put(it.metadata.id, it.metadata.enabledByDefault) }
            installedExternal.forEach { putIfAbsent(it.manifest.id, true) }
        }
    }

    val desiredEnabledIds by pluginPreferences
        .observeEnabledIdsByDefaults(defaultsById)
        .collectAsState(initial = pluginHost.activePluginIds)

    val currentExternalHashes = remember(installedExternal) {
        installedExternal.associate { it.manifest.id to it.packageSha256 }
    }
    val hasRegistryMutation = currentExternalHashes != bootedExternalHashes
    val hasSwitchChange = remember(desiredEnabledIds, pluginHost, externalItems) {
        val allIds = builtInItems.map { it.id } + externalItems.map { it.id }
        allIds.any { id ->
            val booted = bootedEntriesById[id]
            val desired = id in desiredEnabledIds
            val active = id in pluginHost.activePluginIds
            when (booted?.runtimeState) {
                PluginRuntimeState.INCOMPATIBLE,
                PluginRuntimeState.LOAD_FAILED,
                PluginRuntimeState.SAFE_MODE_SKIPPED -> false
                else -> desired != active
            }
        }
    }
    val hasPendingRestart = hasRegistryMutation || hasSwitchChange

    var pluginForSettings by remember { mutableStateOf<SuDuPlugin?>(null) }
    var inspectingPackage by remember { mutableStateOf(false) }
    var pendingInspection by remember { mutableStateOf<PackageInspectionResult.ReadyToInstall?>(null) }
    var rejectedDetail by remember { mutableStateOf<String?>(null) }
    var importQueue by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var importBatchTotal by remember { mutableIntStateOf(0) }
    var importBatchCurrent by remember { mutableIntStateOf(0) }
    var pluginToUninstall by remember { mutableStateOf<InstalledExternalPlugin?>(null) }
    var errorEntryToView by remember { mutableStateOf<ManagedPluginEntry?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    fun showSnackbar(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    fun inspectUri(uri: Uri) {
        scope.launch {
            inspectingPackage = true
            val result = withContext(Dispatchers.IO) {
                val inputStream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                if (inputStream == null) {
                    PackageInspectionResult.Rejected(
                        com.sudu.reader.core.plugin.external.ImportRejectionReason.INVALID_ARCHIVE,
                        "Unable to open selected file"
                    )
                } else {
                    inputStream.use { stream ->
                        externalPluginInstaller.inspectStream(stream, pluginHost.builtInPluginIds)
                    }
                }
            }
            inspectingPackage = false
            when (result) {
                is PackageInspectionResult.ReadyToInstall -> pendingInspection = result
                is PackageInspectionResult.Rejected -> rejectedDetail = result.detail
            }
        }
    }

    fun advanceImportQueue() {
        val next = importQueue.firstOrNull()
        if (next != null) {
            importQueue = importQueue.drop(1)
            importBatchCurrent++
            inspectUri(next)
        } else {
            importBatchTotal = 0
            importBatchCurrent = 0
        }
    }

    fun enqueueImportUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val busy = inspectingPackage || pendingInspection != null || rejectedDetail != null
        if (busy) {
            importQueue = importQueue + uris
            importBatchTotal += uris.size
        } else {
            importBatchTotal = uris.size
            importBatchCurrent = 1
            importQueue = uris.drop(1)
            inspectUri(uris.first())
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            enqueueImportUris(uris)
        }
    }

    LaunchedEffect(pendingImportUri) {
        val uri = pendingImportUri ?: return@LaunchedEffect
        onConsumePendingImportUri()
        enqueueImportUris(listOf(uri))
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text(stringResource(R.string.plugins_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val opened = runCatching {
                                val browserIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(BuildConfig.PLUGIN_DIRECTORY_URL)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(browserIntent)
                            }.isSuccess
                            if (!opened) {
                                showSnackbar(context.getString(R.string.plugins_browse_failed))
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = stringResource(R.string.plugins_browse_community)
                        )
                    }
                    TextButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(stringResource(R.string.plugins_import_action))
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (inspectingPackage) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Safe Mode banner if repeated startup crashes paused external plugins
            AnimatedVisibility(visible = pluginHost.isSafeMode) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = stringResource(R.string.plugins_safe_mode_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = stringResource(R.string.plugins_safe_mode_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(
                                onClick = {
                                    bootCrashGuard.clearSafeMode()
                                    restartApplication(context)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(stringResource(R.string.plugins_safe_mode_exit))
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = hasPendingRestart) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = stringResource(R.string.plugins_restart_banner),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { restartApplication(context) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(stringResource(R.string.plugins_restart_now))
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = stringResource(R.string.plugins_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                    )
                }

                // Section 1: External Plugins
                item {
                    Text(
                        text = stringResource(R.string.plugins_section_external, externalItems.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                if (externalItems.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.plugins_external_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(externalItems, key = { "ext_${it.id}" }) { entry ->
                        val isDesiredEnabled = entry.id in desiredEnabledIds
                        val isCurrentlyActive = entry.id in pluginHost.activePluginIds
                        val bootedHash = bootedExternalHashes[entry.id]
                        val currentHash = entry.externalRecord?.packageSha256
                        val pendingChange = (bootedHash != currentHash) ||
                            (entry.runtimeState !in setOf(
                                PluginRuntimeState.INCOMPATIBLE,
                                PluginRuntimeState.LOAD_FAILED,
                                PluginRuntimeState.SAFE_MODE_SKIPPED
                            ) && isDesiredEnabled != isCurrentlyActive)

                        PluginEntryCard(
                            entry = entry,
                            isDesiredEnabled = isDesiredEnabled,
                            isCurrentlyActive = isCurrentlyActive,
                            pendingChange = pendingChange,
                            onToggle = { enabled ->
                                scope.launch {
                                    pluginPreferences.setPluginEnabled(entry.id, enabled)
                                }
                            },
                            onConfigure = { entry.plugin?.let { pluginForSettings = it } },
                            onViewError = { errorEntryToView = entry },
                            onUninstall = { entry.externalRecord?.let { pluginToUninstall = it } }
                        )
                    }
                }

                // Section 2: Built-in Plugins
                item {
                    Text(
                        text = stringResource(R.string.plugins_section_builtin, builtInItems.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                items(builtInItems, key = { "builtin_${it.id}" }) { entry ->
                    val isDesiredEnabled = entry.id in desiredEnabledIds
                    val isCurrentlyActive = entry.id in pluginHost.activePluginIds
                    val pendingChange = isDesiredEnabled != isCurrentlyActive

                    PluginEntryCard(
                        entry = entry,
                        isDesiredEnabled = isDesiredEnabled,
                        isCurrentlyActive = isCurrentlyActive,
                        pendingChange = pendingChange,
                        onToggle = { enabled ->
                            scope.launch {
                                pluginPreferences.setPluginEnabled(entry.id, enabled)
                            }
                        },
                        onConfigure = { entry.plugin?.let { pluginForSettings = it } },
                        onViewError = null,
                        onUninstall = null
                    )
                }

                item {
                    AiPluginPromptCard(
                        onCopied = { message -> showSnackbar(message) }
                    )
                }
            }
        }
    }

    // Dialog 1: Import Confirmation (supports sequential multi-file plugin import)
    pendingInspection?.let { inspection ->
        PluginImportConfirmDialog(
            inspection = inspection,
            queueProgress = if (importBatchTotal > 1) importBatchCurrent to importBatchTotal else null,
            onConfirmInstall = {
                pendingInspection = null
                scope.launch {
                    val installResult = withContext(Dispatchers.IO) {
                        externalPluginInstaller.commitInstall(inspection)
                    }
                    installResult.onSuccess { record ->
                        pluginPreferences.setPluginEnabled(record.manifest.id, true)
                        showSnackbar(
                            context.getString(
                                R.string.plugins_import_installed_snackbar,
                                record.manifest.toPluginMetadata().name
                            )
                        )
                    }.onFailure { err ->
                        externalPluginInstaller.discardStaged(inspection)
                        showSnackbar(
                            context.getString(
                                R.string.plugins_import_failed_snackbar,
                                err.message ?: "Unknown error"
                            )
                        )
                    }
                    advanceImportQueue()
                }
            },
            onDismiss = {
                externalPluginInstaller.discardStaged(inspection)
                pendingInspection = null
                advanceImportQueue()
            }
        )
    }

    // Dialog 2: Import Rejected
    rejectedDetail?.let { detail ->
        PluginImportRejectedDialog(
            detail = detail,
            onDismiss = {
                rejectedDetail = null
                advanceImportQueue()
            }
        )
    }

    // Dialog 3: Uninstall External Plugin
    pluginToUninstall?.let { record ->
        val displayName = remember(record) { record.manifest.toPluginMetadata().name }
        PluginUninstallDialog(
            pluginName = displayName,
            onConfirm = { clearData ->
                pluginToUninstall = null
                scope.launch {
                    val isActiveNow = record.manifest.id in pluginHost.activePluginIds
                    withContext(Dispatchers.IO) {
                        externalPluginInstaller.uninstall(
                            pluginId = record.manifest.id,
                            clearPluginData = clearData,
                            pluginKvDao = pluginKvDao,
                            deleteFilesNow = !isActiveNow
                        )
                    }
                    pluginPreferences.clearPluginPreference(record.manifest.id)
                    showSnackbar(context.getString(R.string.plugins_uninstalled_snackbar, displayName))
                }
            },
            onDismiss = { pluginToUninstall = null }
        )
    }

    // Dialog 4: Load Error Details
    errorEntryToView?.let { entry ->
        val resolvedName = entry.metadata.resolveName()
        PluginErrorDetailDialog(
            pluginName = resolvedName,
            errorMessage = entry.errorMessage.orEmpty(),
            errorDetail = entry.errorDetail,
            onCopy = { text ->
                if (copyTextToClipboard(context, resolvedName, text)) {
                    showSnackbar(context.getString(R.string.plugins_error_copied))
                }
            },
            onDismiss = { errorEntryToView = null }
        )
    }

    // Bottom Sheet: Plugin-specific Settings
    pluginForSettings?.let { plugin ->
        val pluginCtx = pluginHost.contextFor(plugin.metadata.id)
        if (pluginCtx != null) {
            ModalBottomSheet(
                onDismissRequest = { pluginForSettings = null },
                modifier = Modifier.statusBarsPadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp)
                ) {
                    Text(
                        text = plugin.metadata.resolveName(),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    plugin.SettingsContent(pluginCtx)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginEntryCard(
    entry: ManagedPluginEntry,
    isDesiredEnabled: Boolean,
    isCurrentlyActive: Boolean,
    pendingChange: Boolean,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onViewError: (() -> Unit)?,
    onUninstall: (() -> Unit)?
) {
    val meta = entry.metadata
    val isIncompatible = entry.runtimeState == PluginRuntimeState.INCOMPATIBLE
    val isFailed = entry.runtimeState == PluginRuntimeState.LOAD_FAILED
    val isSafeModeSkipped = entry.runtimeState == PluginRuntimeState.SAFE_MODE_SKIPPED
    val hasSettings = entry.plugin?.hasSettings == true && isCurrentlyActive

    val borderColor = when {
        isFailed || isIncompatible -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
        pendingChange -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(width = 0.75.dp, color = borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = meta.resolveName(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        CategoryBadge(category = meta.category)
                    }
                    Text(
                        text = "${meta.id}  ·  v${meta.version}  ·  ${meta.author}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isDesiredEnabled && !isIncompatible,
                    enabled = !isIncompatible,
                    onCheckedChange = onToggle
                )
            }

            val summary = meta.resolveSummary()
            if (summary.isNotBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isFailed && !entry.errorMessage.isNullOrBlank()) {
                Text(
                    text = entry.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val resolvedCapabilities = meta.resolveCapabilities()
            val externalRecord = entry.externalRecord
            val showBadgesOrActions = resolvedCapabilities.isNotEmpty() ||
                pendingChange ||
                hasSettings ||
                externalRecord != null ||
                isFailed ||
                isIncompatible ||
                isSafeModeSkipped

            if (showBadgesOrActions) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // External trust badge
                    if (externalRecord != null) {
                        val fp = externalRecord.signerFingerprint
                        if (fp != null) {
                            StatusTag(
                                text = stringResource(
                                    R.string.plugins_badge_signed,
                                    PluginSignatureVerifier.formatShortFingerprint(fp).take(11)
                                ),
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                icon = Icons.Rounded.VerifiedUser
                            )
                        } else {
                            StatusTag(
                                text = stringResource(R.string.plugins_badge_unsigned),
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (entry.compatibility is AbiCompatibility.ComposeAbiWarning) {
                        StatusTag(
                            text = stringResource(R.string.plugins_badge_abi_warning),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            icon = Icons.Rounded.WarningAmber
                        )
                    }

                    if (isIncompatible) {
                        StatusTag(
                            text = stringResource(R.string.plugins_badge_incompatible),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            icon = Icons.Rounded.ErrorOutline
                        )
                    }

                    if (isFailed) {
                        StatusTag(
                            text = stringResource(R.string.plugins_badge_load_failed),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            icon = Icons.Rounded.ErrorOutline
                        )
                    }

                    if (isSafeModeSkipped) {
                        StatusTag(
                            text = stringResource(R.string.plugins_badge_safe_mode_skipped),
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }

                    resolvedCapabilities.forEach { cap ->
                        StatusTag(
                            text = cap,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (pendingChange) {
                        StatusTag(
                            text = stringResource(R.string.plugins_pending_restart_tag),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                if (hasSettings || (isFailed && onViewError != null) || onUninstall != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isFailed && onViewError != null) {
                            TextButton(onClick = onViewError) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text(stringResource(R.string.plugins_view_error))
                            }
                        }
                        if (hasSettings) {
                            TextButton(onClick = onConfigure) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text(stringResource(R.string.plugins_configure))
                            }
                        }
                        if (onUninstall != null) {
                            TextButton(
                                onClick = onUninstall,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text(stringResource(R.string.plugins_uninstall))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusTag(
    text: String,
    containerColor: Color,
    contentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor
            )
        }
    }
}

@Composable
private fun AiPluginPromptCard(
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val promptText = stringResource(R.string.plugins_ai_prompt_template, BuildConfig.REPO_URL)
    val clipLabel = stringResource(R.string.plugins_ai_card_title)
    val copiedSnackbar = stringResource(R.string.plugins_ai_copied_snackbar)

    var expanded by remember { mutableStateOf(false) }
    var copyTick by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copyTick) {
        if (copyTick > 0) {
            copied = true
            delay(2000)
            copied = false
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 24.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.plugins_ai_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = stringResource(R.string.plugins_ai_card_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .animateContentSize()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = promptText,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                if (expanded) {
                                    R.string.plugins_ai_prompt_collapse
                                } else {
                                    R.string.plugins_ai_prompt_expand
                                }
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.size(2.dp))
                        Icon(
                            imageVector = if (expanded) {
                                Icons.Rounded.ExpandLess
                            } else {
                                Icons.Rounded.ExpandMore
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (copyTextToClipboard(context, clipLabel, promptText)) {
                        copyTick++
                        onCopied(copiedSnackbar)
                    }
                },
                shape = RoundedCornerShape(10.dp),
                colors = if (copied) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = stringResource(
                        if (copied) R.string.plugins_ai_copied else R.string.plugins_ai_copy_prompt
                    )
                )
            }
        }
    }
}

@Composable
private fun CategoryBadge(category: PluginCategory) {
    val label = when (category) {
        PluginCategory.READING_TOOL -> stringResource(R.string.plugin_cat_reading_tool)
        PluginCategory.COMIC_MEDIA -> stringResource(R.string.plugin_cat_comic_media)
        PluginCategory.READING_MODE -> stringResource(R.string.plugin_cat_reading_mode)
        PluginCategory.BOOK_FORMAT -> stringResource(R.string.plugin_cat_book_format)
        PluginCategory.APPEARANCE -> stringResource(R.string.plugin_cat_appearance)
        PluginCategory.BOOKSHELF -> stringResource(R.string.plugin_cat_bookshelf)
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

internal fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

private fun restartApplication(context: Context) {
    (context.applicationContext as? SuDuApplication)?.reloadContainer()
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    val component = launchIntent.component ?: return
    val restartIntent = Intent.makeRestartActivityTask(component)
    context.startActivity(restartIntent)
    (context as? Activity)?.finishAffinity()
}
