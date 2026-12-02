package com.anand.pbstorage.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anand.pbstorage.R
import com.anand.pbstorage.core.Paths
import com.anand.pbstorage.core.long
import com.anand.pbstorage.core.str
import com.anand.pbstorage.drive.Format
import com.anand.pbstorage.drive.Transfer
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val status by vm.drive.status.collectAsState()
    val version by vm.drive.version.collectAsState()
    val transfers by vm.drive.transfers.list.collectAsState()
    var newFolder by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.uploadUris(ctx, uris, "/") }
    val recent = remember(version) { vm.drive.index.recent(4) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Logo()
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text("Anand_PB_Storage", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                MetaText(stringResource(R.string.app_tagline))
            }
            Box(Modifier.size(40.dp).clip(CircleShape).background(Pb.Line).clickable { vm.tab.value = Tab.SETTINGS }, contentAlignment = Alignment.Center) {
                Text(vm.tg.myName.take(1).ifEmpty { "A" }, fontWeight = FontWeight.SemiBold, color = Pb.Ink2)
            }
        }

        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Pb.Green))
                Text(stringResource(R.string.home_in_files), color = Pb.Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
            }
            RowSpaced {
                Column {
                    Text(Format.bytes(status.bytes), fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                    MetaText(stringResource(R.string.home_no_limit))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.n_files, status.files), fontSize = 13.sp, color = Pb.Muted)
                    Text(stringResource(R.string.n_folders, status.folders), fontSize = 13.sp, color = Pb.Muted)
                }
            }
            FilledTonalButton(onClick = { (ctx as? MainActivity)?.openInFiles() }, modifier = Modifier.fillMaxWidth().height(44.dp), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.open_in_files))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickAction(Icons.Outlined.FileUpload, stringResource(R.string.action_upload), Modifier.weight(1f)) { pick.launch(arrayOf("*/*")) }
            QuickAction(Icons.Outlined.CreateNewFolder, stringResource(R.string.action_new_folder), Modifier.weight(1f)) { newFolder = true }
            QuickAction(Icons.Outlined.Sync, stringResource(R.string.action_sync_chats), Modifier.weight(1f)) { vm.tab.value = Tab.SYNC }
        }

        if (transfers.isNotEmpty()) TransfersCard(vm, transfers)

        RowSpaced {
            Text(stringResource(R.string.recent), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { vm.tab.value = Tab.FILES }) { Text(stringResource(R.string.see_all)) }
        }
        Card(padding = 4.dp) {
            if (recent.isEmpty()) Text(stringResource(R.string.empty_drive), color = Pb.Muted, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
            for (n in recent) {
                val p = n.str("path")!!
                Row(Modifier.fillMaxWidth().clickable { (ctx as? MainActivity)?.openFile(p) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileIcon(Paths.baseOf(p), false, 38.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(Paths.baseOf(p), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MetaText("${Paths.baseOf(Paths.parentOf(p)).ifEmpty { "Anand_PB_Storage" }} · ${Format.bytes(n.long("size") ?: 0)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(n.long("mtime") ?: 0))}")
                    }
                }
            }
        }
    }
    if (newFolder) NewFolderDialog(onDismiss = { newFolder = false }) { name -> newFolder = false; vm.run { vm.drive.mkdir(vm.drive.freePath(Paths.join("/", Paths.safeName(name)))) } }
}

@Composable
fun QuickAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(modifier.height(76.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick), color = Color.White, shape = RoundedCornerShape(16.dp), shadowElevation = 1.dp) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = Pb.Accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun TransfersCard(vm: AppVm, transfers: List<Transfer>) {
    Card {
        RowSpaced {
            Text(stringResource(R.string.transfers), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            val active = transfers.count { it.state == Transfer.State.RUNNING }
            if (active > 0) MetaText(stringResource(R.string.n_active, active))
            else TextButton(onClick = { vm.drive.transfers.clearFinished() }) { Text(stringResource(R.string.clear)) }
        }
        for (t in transfers.takeLast(4)) {
            val arrow = if (t.kind == Transfer.Kind.UP) "↑" else "↓"
            val files = if (t.files > 1) " · " + stringResource(R.string.n_of_m_files, t.filesDone, t.files) else ""
            RowSpaced {
                Text("$arrow ${t.name}$files", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
                Text(when (t.state) {
                    Transfer.State.DONE -> stringResource(R.string.done)
                    Transfer.State.FAILED -> stringResource(R.string.failed)
                    else -> "${Format.bytes(t.done)} / ${Format.bytes(t.total)}"
                }, fontSize = 13.sp, color = if (t.state == Transfer.State.FAILED) Pb.Red else Pb.Muted)
            }
            if (t.state == Transfer.State.RUNNING) Progress(if (t.total > 0) t.done.toFloat() / t.total else 0f, if (t.kind == Transfer.Kind.DOWN) Pb.Green else Pb.Accent)
            t.error?.let { MetaText(it) }
        }
    }
}

@Composable
fun NewFolderDialog(initial: String = "", title: Int = R.string.action_new_folder, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onOk(name.trim()) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
