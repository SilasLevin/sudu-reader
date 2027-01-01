package com.sudu.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sudu.reader.core.data.importer.BookImporter
import com.sudu.reader.core.data.prefs.ReaderSettings
import com.sudu.reader.core.plugin.external.PluginSignatureVerifier
import com.sudu.reader.core.ui.bookshelf.BookshelfScreen
import com.sudu.reader.core.ui.bookshelf.BookshelfViewModel
import com.sudu.reader.core.ui.reader.ReaderScreen
import com.sudu.reader.core.ui.reader.ReaderViewModel
import com.sudu.reader.core.ui.settings.GlobalSettingsScreen
import com.sudu.reader.core.ui.settings.PluginManagerScreen
import com.sudu.reader.core.ui.theme.SuDuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream

class VolumeKeyHandler {
    private var onVolumeUp: (() -> Unit)? = null
    private var onVolumeDown: (() -> Unit)? = null

    fun register(onVolumeUp: () -> Unit, onVolumeDown: () -> Unit) {
        this.onVolumeUp = onVolumeUp
        this.onVolumeDown = onVolumeDown
    }

    fun unregister() {
        onVolumeUp = null
        onVolumeDown = null
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val up = onVolumeUp
        val down = onVolumeDown
        if (up == null && down == null) return false

        return when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (event.action == KeyEvent.ACTION_DOWN) up?.invoke()
                true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) down?.invoke()
                true
            }
            else -> false
        }
    }
}

class MainActivity : ComponentActivity() {

    private val volumeKeyHandler = VolumeKeyHandler()
    private val pendingOpenBookId = MutableStateFlow<Long?>(null)
    private val pendingPluginImportUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as SuDuApplication).container
        handleExternalViewIntent(intent, container)

        setContent {
            val settings by container.preferences.settingsFlow.collectAsState(initial = ReaderSettings())
            val openBookId by pendingOpenBookId.collectAsState()
            val pluginImportUri by pendingPluginImportUri.collectAsState()

            // Clear boot crash guard counter once the app renders stably.
            LaunchedEffect(Unit) {
                delay(2500L)
                container.bootCrashGuard.markBootStable()
            }

            SuDuTheme(appThemeMode = settings.appThemeMode) {
                val navController = rememberNavController()

                LaunchedEffect(openBookId) {
                    val targetId = openBookId ?: return@LaunchedEffect
                    pendingOpenBookId.value = null
                    navController.navigate("reader/$targetId") {
                        launchSingleTop = true
                    }
                }

                LaunchedEffect(pluginImportUri) {
                    if (pluginImportUri != null) {
                        navController.navigate("plugins") {
                            launchSingleTop = true
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = "bookshelf"
                ) {
                    composable("bookshelf") {
                        val bookshelfVm: BookshelfViewModel = viewModel(
                            factory = BookshelfViewModel.factory(
                                container.bookRepository,
                                container.preferences,
                                container.starterBookSeeder
                            )
                        )
                        BookshelfScreen(
                            viewModel = bookshelfVm,
                            pluginHost = container.pluginHost,
                            onOpenBook = { bookId -> navController.navigate("reader/$bookId") },
                            onOpenSettings = { navController.navigate("settings") }
                        )
                    }

                    composable(
                        route = "reader/{bookId}",
                        arguments = listOf(navArgument("bookId") { type = NavType.LongType })
                    ) { backStackEntry ->
                        val bookId = backStackEntry.arguments?.getLong("bookId") ?: return@composable
                        val readerVm: ReaderViewModel = viewModel(
                            key = "reader_$bookId",
                            factory = ReaderViewModel.factory(
                                bookId = bookId,
                                repository = container.bookRepository,
                                preferences = container.preferences,
                                pluginHost = container.pluginHost
                            )
                        )
                        ReaderScreen(
                            viewModel = readerVm,
                            pluginHost = container.pluginHost,
                            volumeKeyHandler = volumeKeyHandler,
                            onOpenPlugins = {
                                navController.navigate("plugins") {
                                    launchSingleTop = true
                                }
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable("settings") {
                        GlobalSettingsScreen(
                            preferences = container.preferences,
                            pluginHost = container.pluginHost,
                            onOpenPlugins = { navController.navigate("plugins") },
                            onOpenUserGuide = { container.starterBookSeeder.ensureGuideBookAvailable() },
                            onOpenBook = { bookId ->
                                navController.navigate("reader/$bookId") {
                                    launchSingleTop = true
                                }
                            },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }

                    composable("plugins") {
                        PluginManagerScreen(
                            pluginHost = container.pluginHost,
                            pluginPreferences = container.pluginPreferences,
                            externalPluginRegistry = container.externalPluginRegistry,
                            externalPluginInstaller = container.externalPluginInstaller,
                            bootCrashGuard = container.bootCrashGuard,
                            pluginKvDao = container.database.pluginKvDao(),
                            pendingImportUri = pluginImportUri,
                            onConsumePendingImportUri = { pendingPluginImportUri.value = null },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val container = (application as SuDuApplication).container
        handleExternalViewIntent(intent, container)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (volumeKeyHandler.handleKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun handleExternalViewIntent(intent: Intent?, container: AppContainer) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri: Uri = intent.data ?: return
        lifecycleScope.launch {
            val isPlugin = withContext(Dispatchers.IO) { isLikelySuduPluginUri(uri) }
            if (isPlugin) {
                pendingPluginImportUri.value = uri
                return@launch
            }
            when (val result = container.bookRepository.importExternalUri(uri)) {
                is BookImporter.SingleImportResult.Imported -> {
                    pendingOpenBookId.value = result.bookId
                }
                is BookImporter.SingleImportResult.Duplicate -> {
                    pendingOpenBookId.value = result.existingBookId
                }
                BookImporter.SingleImportResult.UnsupportedOrFailed -> {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.bookshelf_import_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun isLikelySuduPluginUri(uri: Uri): Boolean {
        val displayName = resolveDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
        if (displayName.endsWith(".suduplugin", ignoreCase = true)) {
            return true
        }
        // Fallback sniff for opaque content:// URIs whose filenames were stripped by sharing apps.
        if (displayName.endsWith(".epub", ignoreCase = true) || displayName.endsWith(".txt", ignoreCase = true)) {
            return false
        }
        return runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(stream.buffered()).use { zis ->
                    var hasManifest = false
                    var hasDex = false
                    var checked = 0
                    while (checked < 64) {
                        val entry = zis.nextEntry ?: break
                        checked++
                        if (entry.name == PluginSignatureVerifier.MANIFEST_ENTRY) hasManifest = true
                        if (entry.name == PluginSignatureVerifier.MAIN_DEX_ENTRY) hasDex = true
                        zis.closeEntry()
                        if (hasManifest && hasDex) return@runCatching true
                    }
                    false
                }
            } ?: false
        }.getOrDefault(false)
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
}
