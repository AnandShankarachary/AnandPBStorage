package com.anand.pbstorage.ui

import android.Manifest
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.anand.pbstorage.R
import com.anand.pbstorage.core.JObj
import com.anand.pbstorage.core.Paths
import com.anand.pbstorage.core.bool
import com.anand.pbstorage.core.long
import com.anand.pbstorage.core.obj
import com.anand.pbstorage.core.str
import com.anand.pbstorage.drive.Drive
import com.anand.pbstorage.drive.Format
import com.anand.pbstorage.drive.Saver
import java.text.DateFormat
import java.util.Date

enum class Filter(val label: Int) { ALL(R.string.filter_all), FOLDERS(R.string.filter_folders), PHOTOS(R.string.filter_photos), VIDEOS(R.string.filter_videos), DOCS(R.string.filter_docs) }

private fun matches(f: Filter, n: JObj): Boolean {
    val dir = n.str("type") == "dir"
    val m = Paths.mimeOf(n.str("path") ?: "")
    return when (f) {
        Filter.ALL -> true
        Filter.FOLDERS -> dir
        Filter.PHOTOS -> !dir && m.startsWith("image/")
        Filter.VIDEOS -> !dir && m.startsWith("video/")
        Filter.DOCS -> !dir && !m.startsWith("image/") && !m.startsWith("video/") && !m.startsWith("audio/")
    }
}

@Composable
private fun metaOf(vm: AppVm, n: JObj): String {
    val p = n.str("path")!!
    if (n.bool("pending")) return stringResource(R.string.uploading)
    if (n.str("type") == "dir") {
        val count = vm.drive.index.list(p).size
        val isChannel = vm.drive.index.meta.obj("pastas")?.obj(Paths.keyOf(p)) != null
        return if (isChannel) stringResource(R.string.private_channel_items, count) else stringResource(R.string.n_items, count)
    }
    val off = vm.drive.offlineCopy(n) != null
    return "${Format.bytes(n.long("size") ?: 0)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(n.long("mtime") ?: 0))}" + if (off) " · " + stringResource(R.string.offline) else ""
}

@Composable
fun FilesScreen(vm: AppVm, wide: Boolean) {
    val ctx = LocalContext.current
    val version by vm.drive.version.collectAsState()
    val folder by vm.folder.collectAsState()
    var filter by remember { mutableStateOf(Filter.ALL) }
    var query by remember { mutableStateOf("") }
    var sheetFor by remember { mutableStateOf<String?>(null) }
    var renameFor by remember { mutableStateOf<String?>(null) }
    var deleteFor by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var fabMenu by remember { mutableStateOf(false) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.uploadUris(ctx, uris, folder) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.uploadTree(ctx, uri, folder) }

    BackHandler(enabled = folder != "/" && !wide) { vm.folder.value = Paths.parentOf(folder) }

    val entries = remember(version, folder, filter, query) {
        val base = if (query.isNotBlank()) vm.drive.index.search(query) else vm.drive.list(folder)
        base.filter { matches(filter, it) }
    }

    val actions = ItemActions(
        open = { p, dir -> if (dir) { vm.folder.value = p; query = "" } else (ctx as? MainActivity)?.openFile(p) },
        download = { sheetFor = it },
        rename = { renameFor = it },
        delete = { deleteFor = it },
        removeOffline = { p -> vm.drive.offlineFile(p).delete(); vm.prefs.offlinePaths = vm.prefs.offlinePaths - p; vm.say(ctx.getString(R.string.offline_removed)) },
    )

    Box(Modifier.fillMaxSize()) {
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                FolderPane(vm, folder, version) { vm.folder.value = it; query = "" }
                Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    RowSpaced {
                        Column(Modifier.weight(1f)) {
                            MetaText("Anand_PB_Storage" + folder.takeIf { it != "/" }.orEmpty().replace("/", " / "))
                            Text(if (folder == "/") "Anand_PB_Storage" else Paths.baseOf(folder), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        if (folder != "/") OutlinedButton(onClick = { sheetFor = folder }, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.download_folder))
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(onClick = { pickFiles.launch(arrayOf("*/*")) }, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Pb.Accent)) {
                            Text(stringResource(R.string.action_upload))
                        }
                    }
                    SearchAndChips(query, { query = it }, filter) { filter = it }
                    LazyVerticalGrid(GridCells.Adaptive(190.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(entries, key = { it.str("path")!! }) { n -> GridTile(vm, n, actions) }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (folder != "/") IconButton(onClick = { vm.folder.value = Paths.parentOf(folder) }) { Icon(Icons.Outlined.ArrowBack, stringResource(R.string.back)) }
                    Text(if (folder == "/") stringResource(R.string.tab_files) else Paths.baseOf(folder), fontSize = 26.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (folder != "/") IconButton(onClick = { sheetFor = folder }) { Icon(Icons.Outlined.FileDownload, stringResource(R.string.download_folder)) }
                }
                Spacer(Modifier.height(12.dp))
                SearchAndChips(query, { query = it }, filter) { filter = it }
                Spacer(Modifier.height(10.dp))
                MetaText(stringResource(R.string.n_items, entries.size))
                Spacer(Modifier.height(8.dp))
                Surface(shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 1.dp, modifier = Modifier.weight(1f, fill = false)) {
                    LazyColumn {
                        if (entries.isEmpty()) item { Text(stringResource(R.string.empty_folder), color = Pb.Muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp)) }
                        items(entries, key = { it.str("path")!! }) { n -> FileRow(vm, n, actions) }
                    }
                }
                Spacer(Modifier.height(90.dp))
            }
        }

        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            FloatingActionButton(onClick = { fabMenu = true }, containerColor = Pb.Accent, contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
                Icon(Icons.Outlined.Add, stringResource(R.string.action_upload))
            }
            DropdownMenu(expanded = fabMenu, onDismissRequest = { fabMenu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.upload_files)) }, onClick = { fabMenu = false; pickFiles.launch(arrayOf("*/*")) })
                DropdownMenuItem(text = { Text(stringResource(R.string.upload_folder)) }, onClick = { fabMenu = false; pickTree.launch(null) })
                DropdownMenuItem(text = { Text(stringResource(R.string.action_new_folder)) }, onClick = { fabMenu = false; newFolder = true })
            }
        }
    }

    sheetFor?.let { p -> DownloadSheet(vm, p) { sheetFor = null } }
    renameFor?.let { p ->
        NewFolderDialog(initial = Paths.baseOf(p), title = R.string.rename, onDismiss = { renameFor = null }) { name ->
            renameFor = null
            vm.run { vm.drive.move(p, Paths.join(Paths.parentOf(p), Paths.safeName(name))) }
        }
    }
    deleteFor?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text(stringResource(R.string.delete_q, Paths.baseOf(p))) },
            text = { Text(stringResource(R.string.delete_explain)) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { deleteFor = null; vm.run { vm.drive.delete(p) } }) { Text(stringResource(R.string.delete), color = Pb.Red) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { deleteFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (newFolder) NewFolderDialog(onDismiss = { newFolder = false }) { name ->
        newFolder = false
        vm.run { vm.drive.mkdir(vm.drive.freePath(Paths.join(folder, Paths.safeName(name)))) }
    }
}

class ItemActions(
    val open: (String, Boolean) -> Unit,
    val download: (String) -> Unit,
    val rename: (String) -> Unit,
    val delete: (String) -> Unit,
    val removeOffline: (String) -> Unit,
)

@Composable
private fun SearchAndChips(query: String, onQuery: (String) -> Unit, filter: Filter, onFilter: (Filter) -> Unit) {
    TextField(
        value = query, onValueChange = onQuery, singleLine = true,
        placeholder = { Text(stringResource(R.string.search_all)) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = Pb.Muted) },
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) } },
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Filter.values().toList()) { f -> FilterChip(selected = f == filter, onClick = { onFilter(f) }, label = { Text(stringResource(f.label)) }) }
    }
}

@Composable
private fun ItemMenu(vm: AppVm, n: JObj, a: ItemActions, expanded: Boolean, onDismiss: () -> Unit) {
    val p = n.str("path")!!
    val dir = n.str("type") == "dir"
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text(stringResource(R.string.open)) }, onClick = { onDismiss(); a.open(p, dir) })
        DropdownMenuItem(text = { Text(stringResource(if (dir) R.string.download_folder else R.string.download)) }, onClick = { onDismiss(); a.download(p) })
        if (!dir && vm.drive.offlineCopy(n) != null) DropdownMenuItem(text = { Text(stringResource(R.string.remove_offline)) }, onClick = { onDismiss(); a.removeOffline(p) })
        DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { onDismiss(); a.rename(p) })
        DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Pb.Red) }, onClick = { onDismiss(); a.delete(p) })
    }
}

@Composable
private fun FileRow(vm: AppVm, n: JObj, a: ItemActions) {
    val p = n.str("path")!!
    val dir = n.str("type") == "dir"
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { a.open(p, dir) }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FileIcon(Paths.baseOf(p), dir)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(Paths.baseOf(p), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MetaText(metaOf(vm, n))
        }
        if (vm.drive.offlineCopy(n) != null) Icon(Icons.Outlined.OfflinePin, stringResource(R.string.offline), tint = Pb.Green, modifier = Modifier.size(18.dp))
        if (!n.bool("pending")) {
            IconButton(onClick = { a.download(p) }) { Icon(Icons.Outlined.FileDownload, stringResource(R.string.download), tint = Pb.Muted) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more), tint = Pb.Muted) }
                ItemMenu(vm, n, a, menu) { menu = false }
            }
        }
    }
}

@Composable
private fun GridTile(vm: AppVm, n: JObj, a: ItemActions) {
    val p = n.str("path")!!
    val dir = n.str("type") == "dir"
    var menu by remember { mutableStateOf(false) }
    val k = kindOf(Paths.baseOf(p), dir)
    Surface(shape = RoundedCornerShape(18.dp), color = Color.White, shadowElevation = 1.dp, modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { a.open(p, dir) }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(12.dp)).background(k.bg), contentAlignment = Alignment.Center) {
                Icon(k.icon, null, tint = k.fg, modifier = Modifier.size(40.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Paths.baseOf(p), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    MetaText(metaOf(vm, n))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more), tint = Pb.Muted) }
                    ItemMenu(vm, n, a, menu) { menu = false }
                }
            }
        }
    }
}

/** Tablet: folder list beside the files. */
@Composable
private fun FolderPane(vm: AppVm, current: String, version: Long, onPick: (String) -> Unit) {
    val status by vm.drive.status.collectAsState()
    val tops = remember(version) { vm.drive.list("/").filter { it.str("type") == "dir" } }
    val transfers by vm.drive.transfers.list.collectAsState()
    Column(Modifier.width(340.dp).fillMaxHeight().background(Color.White).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text("Anand_PB_Storage", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            MetaText(Format.bytes(status.bytes) + " · " + stringResource(R.string.n_files, status.files))
        }
        SectionLabel(stringResource(R.string.filter_folders))
        LazyColumn(Modifier.weight(1f)) {
            item { PaneRow("Anand_PB_Storage", stringResource(R.string.all_files), current == "/") { onPick("/") } }
            items(tops, key = { it.str("path")!! }) { n ->
                val p = n.str("path")!!
                PaneRow(Paths.baseOf(p), metaOf(vm, n), Paths.keyOf(current) == Paths.keyOf(p) || Paths.keyOf(current).startsWith(Paths.keyOf(p) + "/")) { onPick(p) }
            }
        }
        val active = transfers.filter { it.state == com.anand.pbstorage.drive.Transfer.State.RUNNING }
        if (active.isNotEmpty()) TransfersCard(vm, active)
    }
}

@Composable
private fun PaneRow(title: String, meta: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (selected) Pb.AccentSoft else Color.Transparent).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        FileIcon(title, true, 36.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MetaText(meta)
        }
    }
}

// ---------- the download sheet (mockup 7) ----------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheet(vm: AppVm, path: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val node = vm.drive.get(path) ?: run { onDismiss(); return }
    val dir = node.str("type") == "dir"
    val plan = remember(path) { vm.drive.plan(path) }
    var mode by remember { mutableStateOf(Drive.DownloadMode.COPY) }
    var keep by remember { mutableStateOf(vm.prefs.keepStructure) }
    var wifi by remember { mutableStateOf(vm.prefs.wifiOnly) }
    var notify by remember { mutableStateOf(vm.prefs.notifyDone) }
    var saveTo by remember { mutableStateOf(Saver.describe(vm.prefs)) }
    val pickDir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            vm.prefs.downloadTreeUri = uri.toString(); saveTo = Saver.describe(vm.prefs)
        }
    }
    val writePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) { vm.drive.download(path, mode); onDismiss() } }

    fun start() {
        vm.prefs.keepStructure = keep; vm.prefs.wifiOnly = wifi; vm.prefs.notifyDone = notify
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        if (wifi && cm.isActiveNetworkMetered) { vm.say(ctx.getString(R.string.need_wifi)); return }
        if (plan.bytes > plan.freeBytes) { vm.say(ctx.getString(R.string.not_enough_space)); return }
        if (mode == Drive.DownloadMode.COPY && vm.prefs.downloadTreeUri.isEmpty() && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            writePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        vm.drive.download(path, mode)
        vm.say(ctx.getString(R.string.download_started))
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Color.White) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileIcon(Paths.baseOf(path).ifEmpty { "Anand_PB_Storage" }, dir, 48.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(Paths.baseOf(path).ifEmpty { "Anand_PB_Storage" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    MetaText(if (dir) stringResource(R.string.plan_folder, plan.files, plan.subfolders, Format.bytes(plan.bytes)) else Format.bytes(plan.bytes))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCard(stringResource(R.string.mode_copy), stringResource(R.string.mode_copy_hint), mode == Drive.DownloadMode.COPY, Modifier.weight(1f)) { mode = Drive.DownloadMode.COPY }
                ModeCard(stringResource(R.string.mode_offline), stringResource(R.string.mode_offline_hint), mode == Drive.DownloadMode.OFFLINE, Modifier.weight(1f)) { mode = Drive.DownloadMode.OFFLINE }
            }
            Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Pb.Line), color = Color.White) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            MetaText(stringResource(R.string.save_to))
                            Text(if (mode == Drive.DownloadMode.COPY) saveTo + (if (dir && keep) " / " + Paths.baseOf(path) else "") else stringResource(R.string.app_storage_offline),
                                fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        if (mode == Drive.DownloadMode.COPY) OutlinedButton(onClick = { pickDir.launch(null) }, shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.change)) }
                    }
                    HorizontalDivider(color = Pb.Line)
                    if (dir) CheckRow(stringResource(R.string.keep_structure), stringResource(R.string.keep_structure_hint, plan.subfolders), keep) { keep = it }
                    CheckRow(stringResource(R.string.wifi_only), stringResource(R.string.wifi_only_hint), wifi) { wifi = it }
                    CheckRow(stringResource(R.string.notify_done), stringResource(R.string.notify_done_hint), notify) { notify = it }
                }
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pb.Ground).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.VerifiedUser, null, tint = Pb.Green, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.resume_note, Format.bytes(plan.bytes), Format.bytes(plan.freeBytes)), fontSize = 12.sp, color = Pb.Ink2,
                    lineHeight = 17.sp, modifier = Modifier.padding(start = 8.dp))
            }
            Button(onClick = { start() }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Pb.Accent)) {
                Icon(Icons.Outlined.FileDownload, null); Spacer(Modifier.width(8.dp))
                Text(stringResource(if (mode == Drive.DownloadMode.COPY) R.string.download_n else R.string.keep_offline_n, Format.bytes(plan.bytes)), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ModeCard(title: String, hint: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).border(1.5.dp, if (selected) Pb.Accent else Color(0xFFDDE2EA), RoundedCornerShape(14.dp))
        .background(if (selected) Pb.AccentSoft else Color.White).clickable(onClick = onClick).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(hint, fontSize = 12.sp, color = Pb.Ink2, lineHeight = 16.sp)
    }
}

@Composable
private fun CheckRow(label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, colors = CheckboxDefaults.colors(checkedColor = Pb.Accent))
        Column {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            MetaText(hint)
        }
    }
}
