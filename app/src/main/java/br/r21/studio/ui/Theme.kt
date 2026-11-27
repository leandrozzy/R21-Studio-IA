package br.r21.studio.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val R21Red = Color(0xFFE10B1F)
val R21Gold = Color(0xFFFFC53D)

private val Dark: ColorScheme = darkColorScheme(
    primary = R21Red, onPrimary = Color.White, secondary = R21Gold, onSecondary = Color.Black,
    background = Color(0xFF0B0B0D), surface = Color(0xFF141417), surfaceVariant = Color(0xFF212126),
    onBackground = Color(0xFFF2F2F2), onSurface = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFFB8B8C0),
    error = Color(0xFFFF6B6B), primaryContainer = Color(0xFF5A0610), onPrimaryContainer = Color.White,
)
private val Light: ColorScheme = lightColorScheme(
    primary = Color(0xFFC40A1A), onPrimary = Color.White, secondary = Color(0xFF8A6200), onSecondary = Color.White,
    background = Color(0xFFF7F7F8), surface = Color.White, surfaceVariant = Color(0xFFE9E9EC),
    onBackground = Color(0xFF111114), onSurface = Color(0xFF111114), onSurfaceVariant = Color(0xFF55555C),
    primaryContainer = Color(0xFFFFD9DB), onPrimaryContainer = Color(0xFF3A0006),
)

@Composable
fun R21Theme(mode: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val head = remember {
        try { FontFamily(Font("fonts/BarlowCondensed-Bold.ttf", ctx.assets, FontWeight.Bold), Font("fonts/BarlowCondensed-ExtraBold.ttf", ctx.assets, FontWeight.ExtraBold)) } catch (_: Exception) { FontFamily.Default }
    }
    val base = Typography()
    val typo = base.copy(
        headlineLarge = TextStyle(fontFamily = head, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp),
        headlineMedium = TextStyle(fontFamily = head, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp),
        headlineSmall = TextStyle(fontFamily = head, fontWeight = FontWeight.Bold, fontSize = 24.sp),
        titleLarge = TextStyle(fontFamily = head, fontWeight = FontWeight.Bold, fontSize = 22.sp),
        titleMedium = TextStyle(fontFamily = head, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    )
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = typo, content = content)
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun <T> ChipRow(options: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp)); Switch(checked, onChange)
    }
}

private val thumbCache = android.util.LruCache<String, Bitmap>(40)

@Composable
fun rememberVideoThumb(uri: Uri, atUs: Long = 1_000_000L, key: String = uri.toString()): Bitmap? {
    val ctx = LocalContext.current
    var bmp by remember(key, atUs) { mutableStateOf(thumbCache.get("$key@$atUs")) }
    LaunchedEffect(key, atUs) {
        if (bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(ctx, uri)
                    mmr.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480)
                } catch (_: Exception) { null } finally { try { mmr.release() } catch (_: Exception) {} }
            }?.also { thumbCache.put("$key@$atUs", it) }
        }
    }
    return bmp
}

fun fmtTime(us: Long): String { val s = us / 1_000_000; return "%d:%02d".format(s / 60, s % 60) }
fun fmtSize(b: Long): String = when { b > 1L shl 30 -> "%.1f GB".format(b / 1073741824.0); b > 1L shl 20 -> "%.0f MB".format(b / 1048576.0); else -> "%d KB".format(b / 1024) }

@Suppress("unused") private val w = Modifier.width(1.dp)
