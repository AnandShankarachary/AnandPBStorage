package com.anand.pbstorage.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.anand.pbstorage.Workers
import com.anand.pbstorage.drive.Drive
import java.text.DateFormat
import java.util.Date

private val AVATARS = listOf(Color(0xFF2F5BEA), Color(0xFFB42318), Color(0xFF12805C), Color(0xFF9A5B00), Color(0xFF5B3CC4), Color(0xFF0E7C86))

@Composable
fun SyncScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val status by vm.drive.status.collectAsState()
    val version by vm.drive.version.collectAsState()
    var chats by remember { mutableStateOf<List<Drive.SyncChat>?>(null) }
    var query by remember { mutableStateOf("") }
    var auto by remember { mutableStateOf(vm.prefs.autoSync) }
    LaunchedEffect(Unit) { try { chats = vm.drive.conversations() } catch (e: Exception) { chats = emptyList(); vm.say(e.message ?: "") } }
    val last = remember(version) { vm.drive.lastSync() }
    val selected = chats?.count { it.on } ?: vm.drive.selectedChats()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.padding(top = 16.dp)) {
            Text(stringResource(R.string.tab_sync_title), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sync_sub), fontSize = 14.sp, color = Pb.Muted, lineHeight = 20.sp)
        }
        Card {
            RowSpaced {
                Column(Modifier.weight(1f)) {
                    Text(if (status.syncing) stringResource(R.string.syncing) else if (last > 0) stringResource(R.string.last_synced, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last))) else stringResource(R.string.not_synced),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    MetaText(if (status.syncing && status.syncProgress.isNotEmpty()) status.syncProgress else stringResource(R.string.n_chats_selected, selected))
                }
                Button(onClick = { vm.run { val n = vm.drive.syncChats(); vm.say(ctx.getString(R.string.sync_done, n)) } }, enabled = !status.syncing && selected > 0,
                    shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Pb.Accent)) {
                    if (status.syncing) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp) else Text(stringResource(R.string.sync_now))
                }
            }
            HorizontalDivider(color = Pb.Line)
            RowSpaced {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.auto_sync), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    MetaText(stringResource(if (vm.prefs.wifiOnly) R.string.auto_sync_hint_wifi else R.string.auto_sync_hint))
                }
                Switch(checked = auto, onCheckedChange = { auto = it; vm.prefs.autoSync = it; Workers.schedule(ctx) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Pb.Accent))
            }
        }
        TextField(value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.search_chats)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = Pb.Muted) }, shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
            modifier = Modifier.fillMaxWidth())
        Surface(shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 1.dp, modifier = Modifier.weight(1f, fill = false).padding(bottom = 16.dp)) {
            val list = chats
            if (list == null) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pb.Accent) }
            else LazyColumn {
                val shown = list.filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
                items(shown, key = { it.key }) { c ->
                    val title = if (c.kind == "salvas") stringResource(R.string.saved_messages) else c.title
                    val meta = listOfNotNull(
                        stringResource(when (c.kind) { "salvas" -> R.string.kind_yours; "canal" -> R.string.kind_channel; else -> R.string.kind_group }),
                        if (c.creator && c.kind != "salvas") stringResource(R.string.kind_yours) else null,
                        if (c.synced) stringResource(R.string.synced) else null,
                    ).distinct().joinToString(" · ")
                    Row(Modifier.fillMaxWidth().clickable {
                        val updated = list.map { if (it.key == c.key) it.copy(on = !it.on) else it }
                        chats = updated
                        vm.drive.saveSyncChoice(updated)
                    }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(AVATARS[Math.floorMod(c.key.hashCode(), AVATARS.size)]), contentAlignment = Alignment.Center) {
                            Text(title.take(1), color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            MetaText(meta)
                        }
                        Checkbox(checked = c.on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Pb.Accent))
                    }
                }
            }
        }
    }
}
