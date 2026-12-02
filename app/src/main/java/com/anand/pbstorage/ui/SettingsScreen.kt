package com.anand.pbstorage.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anand.pbstorage.R
import com.anand.pbstorage.Workers
import com.anand.pbstorage.drive.Format
import com.anand.pbstorage.drive.Saver
import java.text.DateFormat
import java.util.Date

@Composable
private fun Divider() = HorizontalDivider(color = Pb.Line, modifier = Modifier.padding(start = 16.dp))

@Composable
private fun ToggleRow(label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            MetaText(hint)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Pb.Accent))
    }
}

@Composable
private fun LinkRow(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (value.isNotEmpty()) MetaText(value)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = Pb.Muted)
    }
}

@Composable
fun SettingsScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val status by vm.drive.status.collectAsState()
    var cam by remember { mutableStateOf(vm.prefs.cameraBackup) }
    var wifi by remember { mutableStateOf(vm.prefs.wifiOnly) }
    var thumbs by remember { mutableStateOf(vm.prefs.showThumbnails) }
    var langDialog by remember { mutableStateOf(false) }
    var signOut by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { cacheBytes = vm.tg.cacheBytes() }

    val mediaPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) { cam = true; vm.prefs.cameraBackup = true; vm.prefs.cameraBackupSince = 0; Workers.schedule(ctx); vm.run { vm.drive.backupCamera() } }
    }
    fun setCamera(on: Boolean) {
        if (!on) { cam = false; vm.prefs.cameraBackup = false; Workers.schedule(ctx); return }
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        mediaPerm.launch(perms)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.tab_settings), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Pb.Line), contentAlignment = Alignment.Center) {
                    Text(vm.tg.myName.take(1).ifEmpty { "A" }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Pb.Ink2)
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(vm.tg.myName.ifEmpty { "Telegram" }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    MetaText(stringResource(R.string.storage_channel, status.channelTitle))
                }
            }
        }

        SectionLabel(stringResource(R.string.general))
        Card(padding = 0.dp) {
            val langName = when (vm.prefs.language) { "pt" -> "Português (Brasil)"; else -> "English (US)" }
            LinkRow(stringResource(R.string.language), langName) { langDialog = true }
            Divider()
            ToggleRow(stringResource(R.string.camera_backup), stringResource(R.string.camera_backup_hint), cam) { setCamera(it) }
            Divider()
            ToggleRow(stringResource(R.string.wifi_only_uploads), stringResource(R.string.wifi_only_uploads_hint), wifi) { wifi = it; vm.prefs.wifiOnly = it; Workers.schedule(ctx) }
            Divider()
            ToggleRow(stringResource(R.string.show_thumbs), stringResource(R.string.show_thumbs_hint), thumbs) { thumbs = it; vm.prefs.showThumbnails = it }
            Divider()
            LinkRow(stringResource(R.string.storage_downloads), stringResource(R.string.storage_downloads_hint, Format.bytes(cacheBytes), "${vm.prefs.maxCacheGb} GB")) { vm.storageOpen.value = true }
        }

        SectionLabel(stringResource(R.string.account_data))
        Card(padding = 0.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.same_as_pc), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    MetaText(if (status.lastIndexSave > 0) stringResource(R.string.index_saved_at, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(status.lastIndexSave)))
                    else stringResource(R.string.index_shared))
                }
                OutlinedButton(onClick = { vm.run { val changed = vm.drive.refreshRemote(); vm.say(ctx.getString(if (changed) R.string.pc_changes_applied else R.string.up_to_date)) } },
                    shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.refresh)) }
            }
            Divider()
            LinkRow(stringResource(R.string.save_index_now), "") { vm.run { vm.drive.backupNow(); vm.say(ctx.getString(R.string.index_saved)) } }
            Divider()
            Text(stringResource(R.string.sign_out), color = Pb.Red, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth().clickable { signOut = true }.padding(16.dp))
        }
        Spacer(Modifier.height(8.dp))
        MetaText("Anand_PB_Storage ${com.anand.pbstorage.BuildConfig.VERSION_NAME}")
    }

    if (langDialog) AlertDialog(
        onDismissRequest = { langDialog = false },
        title = { Text(stringResource(R.string.language)) },
        text = {
            Column {
                for ((code, name) in listOf("en" to "English (US)", "pt" to "Português (Brasil)")) {
                    Row(Modifier.fillMaxWidth().clickable {
                        langDialog = false
                        if (vm.prefs.language != code) { vm.prefs.language = code; (ctx as? Activity)?.recreate() }
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = vm.prefs.language == code, onClick = null)
                        Spacer(Modifier.width(8.dp)); Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { langDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (signOut) AlertDialog(
        onDismissRequest = { signOut = false },
        title = { Text(stringResource(R.string.sign_out_q)) },
        text = { Text(stringResource(R.string.sign_out_explain)) },
        confirmButton = { TextButton(onClick = { signOut = false; vm.run { vm.drive.signOut() } }) { Text(stringResource(R.string.sign_out), color = Pb.Red) } },
        dismissButton = { TextButton(onClick = { signOut = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------- Storage & downloads (mockup 8) ----------
@Composable
fun StorageScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var gb by remember { mutableStateOf(vm.prefs.maxCacheGb) }
    var used by remember { mutableLongStateOf(0L) }
    var previews by remember { mutableStateOf(0L to 0) }
    var parallel by remember { mutableStateOf(vm.prefs.parallelDownloads) }
    var saveTo by remember { mutableStateOf(Saver.describe(vm.prefs)) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) { used = vm.tg.cacheBytes(); previews = vm.drive.previewStats() }
    val offlineCount = vm.prefs.offlinePaths.size
    val free = remember { try { android.os.StatFs(ctx.filesDir.path).availableBytes } catch (_: Exception) { 0L } }
    val pickDir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            vm.prefs.downloadTreeUri = uri.toString(); saveTo = Saver.describe(vm.prefs)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = { vm.storageOpen.value = false }) {
            Icon(Icons.Outlined.ArrowBack, null, Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.tab_settings))
        }
        Text(stringResource(R.string.storage_downloads), fontSize = 26.sp, fontWeight = FontWeight.Bold)

        SectionLabel(stringResource(R.string.local_cache))
        Card {
            RowSpaced {
                Text(stringResource(R.string.max_local_cache), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { gb = (gb - 1).coerceAtLeast(1); vm.prefs.maxCacheGb = gb }, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(44.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("−", fontSize = 18.sp) }
                Text("$gb GB", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp))
                OutlinedButton(onClick = { gb = (gb + 1).coerceAtMost(500); vm.prefs.maxCacheGb = gb }, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(44.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("+", fontSize = 18.sp) }
            }
            Progress(used.toFloat() / (gb * 1024f * 1024f * 1024f))
            RowSpaced {
                MetaText(stringResource(R.string.used_of, Format.bytes(used), "$gb GB"))
                MetaText(stringResource(R.string.free_on_phone, Format.bytes(free)))
            }
            Text(stringResource(R.string.local_cache_hint), fontSize = 12.sp, color = Pb.Muted, lineHeight = 18.sp)
            OutlinedButton(onClick = { vm.run { vm.drive.clearCache(); tick++; vm.say(ctx.getString(R.string.cache_cleared)) } }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text(stringResource(R.string.clear_local_cache))
            }
        }

        SectionLabel(stringResource(R.string.preview_cache))
        Card {
            Text(stringResource(R.string.preview_cache_hint), fontSize = 12.sp, color = Pb.Muted, lineHeight = 18.sp)
            RowSpaced {
                Text(stringResource(R.string.in_use, Format.bytes(previews.first), previews.second), fontSize = 14.sp)
                OutlinedButton(onClick = { vm.drive.clearPreviews(); tick++ }, shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.clear)) }
            }
        }

        SectionLabel(stringResource(R.string.downloads))
        Card(padding = 0.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.save_downloads_to), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    MetaText(saveTo)
                }
                if (vm.prefs.downloadTreeUri.isNotEmpty()) TextButton(onClick = { vm.prefs.downloadTreeUri = ""; saveTo = Saver.describe(vm.prefs) }) { Text(stringResource(R.string.reset)) }
                OutlinedButton(onClick = { pickDir.launch(null) }, shape = RoundedCornerShape(10.dp)) { Text(stringResource(R.string.change)) }
            }
            Divider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.parallel_downloads), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    MetaText(stringResource(R.string.parallel_downloads_hint))
                }
                TextButton(onClick = { parallel = if (parallel >= 8) 1 else parallel + 1; vm.prefs.parallelDownloads = parallel }) { Text("$parallel", fontSize = 16.sp) }
            }
            Divider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.offline_files), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    MetaText(stringResource(R.string.n_files, offlineCount))
                }
                if (offlineCount > 0) TextButton(onClick = {
                    java.io.File(ctx.filesDir, "offline").deleteRecursively(); vm.prefs.offlinePaths = emptySet(); tick++
                }) { Text(stringResource(R.string.remove_all), color = Pb.Red) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
