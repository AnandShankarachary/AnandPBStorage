package com.anand.pbstorage.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anand.pbstorage.core.Paths

/** Colours from the approved mockups. */
object Pb {
    val Accent = Color(0xFF2F5BEA)
    val AccentSoft = Color(0xFFEEF2FD)
    val Ground = Color(0xFFF5F6F8)
    val Ink = Color(0xFF14171C)
    val Ink2 = Color(0xFF2B3440)
    val Muted = Color(0xFF5B6472)
    val Line = Color(0xFFE4E8F0)
    val Green = Color(0xFF12805C)
    val Red = Color(0xFFB42318)
}

private val scheme = lightColorScheme(
    primary = Pb.Accent, onPrimary = Color.White, primaryContainer = Pb.AccentSoft, onPrimaryContainer = Pb.Accent,
    secondary = Pb.Green, background = Pb.Ground, onBackground = Pb.Ink, surface = Color.White, onSurface = Pb.Ink,
    surfaceVariant = Pb.Ground, onSurfaceVariant = Pb.Muted, outline = Color(0xFFDDE2EA), outlineVariant = Pb.Line, error = Pb.Red,
    surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White,
)

@Composable
fun PbTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 1.dp) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun SectionLabel(text: String) =
    Text(text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Pb.Muted, letterSpacing = 0.4.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))

@Composable
fun Logo(size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(Pb.Accent), contentAlignment = Alignment.Center) {
        Text("PB", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.38f).sp)
    }
}

@Composable
fun Progress(fraction: Float, color: Color = Pb.Accent) =
    LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
        color = color, trackColor = Pb.Line)

data class FileKind(val icon: ImageVector, val bg: Color, val fg: Color)

fun kindOf(name: String, dir: Boolean): FileKind {
    if (dir) return FileKind(Icons.Outlined.Folder, Pb.AccentSoft, Pb.Accent)
    val m = Paths.mimeOf(name)
    return when {
        m.startsWith("image/") -> FileKind(Icons.Outlined.Image, Color(0xFFE8F3EC), Pb.Green)
        m.startsWith("video/") -> FileKind(Icons.Outlined.Movie, Pb.AccentSoft, Pb.Accent)
        m.startsWith("audio/") -> FileKind(Icons.Outlined.MusicNote, Color(0xFFF1ECFE), Color(0xFF5B3CC4))
        m == "application/pdf" -> FileKind(Icons.Outlined.PictureAsPdf, Color(0xFFFDECEC), Pb.Red)
        m.contains("zip") || m.contains("rar") || m.contains("7z") -> FileKind(Icons.Outlined.Archive, Color(0xFFF1ECFE), Color(0xFF5B3CC4))
        m.contains("sheet") || m.contains("excel") || m.contains("word") || m.startsWith("text/") -> FileKind(Icons.Outlined.Description, Color(0xFFFFF4E5), Color(0xFF9A5B00))
        else -> FileKind(Icons.Outlined.InsertDriveFile, Pb.Ground, Pb.Ink2)
    }
}

@Composable
fun FileIcon(name: String, dir: Boolean, size: Dp = 40.dp) {
    val k = kindOf(name, dir)
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(k.bg), contentAlignment = Alignment.Center) {
        Icon(k.icon, contentDescription = null, tint = k.fg, modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
fun MetaText(text: String) = Text(text, fontSize = 12.sp, color = Pb.Muted)

@Composable
fun RowSpaced(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { content() }
