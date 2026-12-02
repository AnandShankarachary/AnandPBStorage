package com.anand.pbstorage.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anand.pbstorage.PbApp
import com.anand.pbstorage.Prefs
import com.anand.pbstorage.R
import com.anand.pbstorage.core.Paths
import com.anand.pbstorage.provider.PbProvider
import com.anand.pbstorage.tg.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

enum class Tab { HOME, FILES, SYNC, SETTINGS }

class AppVm(app: Application) : AndroidViewModel(app) {
    val pb = app as PbApp
    val drive get() = pb.drive
    val tg get() = pb.tg
    val prefs get() = pb.prefs
    val message = MutableStateFlow<String?>(null)
    val tab = MutableStateFlow(Tab.HOME)
    val storageOpen = MutableStateFlow(false)
    val folder = MutableStateFlow("/")

    fun run(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { message.value = e.message ?: e.toString() }
    }

    fun say(text: String) { message.value = text }

    /** Uploads files picked on the phone into [folder]. */
    fun uploadUris(ctx: Context, uris: List<Uri>, folder: String) {
        for (u in uris) run {
            var name = "file"; var size = -1L
            ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0) ?: name; if (!c.isNull(1)) size = c.getLong(1) }
            }
            val ins = ctx.contentResolver.openInputStream(u) ?: return@run
            drive.upload(ins, drive.freePath(Paths.join(folder, Paths.safeName(name))), size)
        }
    }

    /** Uploads a whole phone folder (picked with the system picker), keeping its structure. */
    fun uploadTree(ctx: Context, tree: Uri, folder: String) = run {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val rootName = ctx.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, root), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Folder"
        val dest = drive.freePath(Paths.join(folder, Paths.safeName(rootName)))
        drive.mkdir(dest)
        suspend fun walk(docId: String, path: String) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val items = ArrayList<Triple<String, String, String>>()
            ctx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                while (c.moveToNext()) items.add(Triple(c.getString(0), c.getString(1) ?: "item", c.getString(2) ?: ""))
            }
            for ((id, name, mime) in items) {
                val p = Paths.join(path, Paths.safeName(name))
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { drive.index.mkdirp(p); walk(id, p) }
                else ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.let { drive.upload(it, p, -1) }
            }
        }
        walk(root, dest)
    }
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) {
        val lang = Prefs(base).language
        if (lang.isEmpty()) { super.attachBaseContext(base); return }
        val loc = Locale(lang)
        Locale.setDefault(loc)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { PbTheme { AppRoot() } }
    }

    /** Opens the drive in the system Files app. */
    fun openInFiles() {
        val root = DocumentsContract.buildRootUri(PbProvider.AUTHORITY, "pb")
        val tries = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(root, DocumentsContract.Root.MIME_TYPE_ITEM),
            Intent(Intent.ACTION_VIEW, DocumentsContract.buildDocumentUri(PbProvider.AUTHORITY, "/")),
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(PbProvider.AUTHORITY, "/")),
        )
        for (i in tries) try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
    }

    /** Opens a drive file in another app (streams from Telegram through the Files provider). */
    fun openFile(path: String) {
        val uri = DocumentsContract.buildDocumentUri(PbProvider.AUTHORITY, path)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, Paths.mimeOf(path)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, Paths.baseOf(path))) } catch (_: Exception) {}
    }
}

@Composable
fun AppRoot(vm: AppVm = viewModel()) {
    val auth by vm.tg.auth.collectAsState()
    val status by vm.drive.status.collectAsState()
    val needLogin = auth !is AuthState.Ready && auth !is AuthState.LoggingOut
    if (needLogin) { LoginScreen(vm, auth); return }
    if (!status.ready) { ConnectingScreen(vm, status); return }

    val tab by vm.tab.collectAsState()
    val storageOpen by vm.storageOpen.collectAsState()
    val msg by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.message.value = null } }
    BackHandler(enabled = storageOpen || tab != Tab.HOME) {
        if (storageOpen) vm.storageOpen.value = false else vm.tab.value = Tab.HOME
    }

    val wide = LocalConfiguration.current.screenWidthDp >= 840
    val items = listOf(
        Triple(Tab.HOME, Icons.Outlined.Home, R.string.tab_home),
        Triple(Tab.FILES, Icons.Outlined.Folder, R.string.tab_files),
        Triple(Tab.SYNC, Icons.Outlined.Sync, R.string.tab_sync),
        Triple(Tab.SETTINGS, Icons.Outlined.Settings, R.string.tab_settings),
    )
    val content: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            when {
                storageOpen -> StorageScreen(vm)
                tab == Tab.HOME -> HomeScreen(vm)
                tab == Tab.FILES -> FilesScreen(vm, wide)
                tab == Tab.SYNC -> SyncScreen(vm)
                else -> SettingsScreen(vm)
            }
        }
    }
    if (wide) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = Pb.Ground) { pad ->
            Row(Modifier.fillMaxSize().padding(pad)) {
                NavigationRail(containerColor = androidx.compose.ui.graphics.Color.White, header = { Logo(44.dp) }) {
                    for ((t, icon, label) in items) NavigationRailItem(selected = tab == t && !storageOpen,
                        onClick = { vm.storageOpen.value = false; vm.tab.value = t },
                        icon = { Icon(icon, contentDescription = null) }, label = { Text(stringResource(label)) })
                }
                content(Modifier.weight(1f).fillMaxSize())
            }
        }
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            containerColor = Pb.Ground,
            bottomBar = {
                NavigationBar(containerColor = androidx.compose.ui.graphics.Color.White) {
                    for ((t, icon, label) in items) NavigationBarItem(selected = tab == t && !storageOpen,
                        onClick = { vm.storageOpen.value = false; vm.tab.value = t },
                        icon = { Icon(icon, contentDescription = null) }, label = { Text(stringResource(label)) })
                }
            },
        ) { pad -> content(Modifier.padding(pad).fillMaxSize()) }
    }
}
