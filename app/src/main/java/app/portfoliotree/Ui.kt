package app.portfoliotree

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The app's one palette: navy surfaces and buttons. Red, yellow and green are kept for scores and for profit and loss. */
internal object Tone {
    val bg = Color(0xFF0F1B30)
    val card = Color(0xFF1A2944)
    val raised = Color(0xFF24365A)
    val ink = Color(0xFFF1F5FB)
    val muted = Color(0xFFA9B6CC)
    /** Outline of buttons, and the fainter one of cards that only show information. */
    val edge = Color(0xFF6F84AB)
    val line = Color(0xFF33466A)
    val track = Color(0xFF2E4064)
    /** Filled buttons and whatever is selected, with the text on top of it. */
    val main = Color(0xFFDCE6F7)
    val onMain = Color(0xFF13233F)
    val accent = Color(0xFF9DBDF5)
    val red = Color(0xFFF07A70)
    val yellow = Color(0xFFE8B931)
    val green = Color(0xFF45C486)
    val redBg = Color(0xFF4A252C)
    val yellowBg = Color(0xFF43391C)
    val greenBg = Color(0xFF17432F)
}

internal val TAP_EDGE = Tone.edge

/** Green ring and the words after a name: it is in its DCA zone now (see DcaZone). */
@Composable
internal fun DcaZoneTag(modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(
        Modifier.size(12.dp).border(2.dp, Tone.green, RoundedCornerShape(50))
    )
    Text("DCA Zone", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Tone.green, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 5.dp))
}

@Composable
internal fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Tone.main, onPrimary = Tone.onMain, primaryContainer = Tone.raised, onPrimaryContainer = Tone.ink,
        secondary = Tone.accent, onSecondary = Tone.onMain, secondaryContainer = Tone.main, onSecondaryContainer = Tone.onMain,
        tertiary = Tone.accent, onTertiary = Tone.onMain, tertiaryContainer = Tone.raised, onTertiaryContainer = Tone.ink,
        background = Tone.bg, onBackground = Tone.ink, surface = Tone.bg, onSurface = Tone.ink,
        surfaceVariant = Tone.card, onSurfaceVariant = Tone.muted, surfaceTint = Tone.card,
        outline = Tone.edge, outlineVariant = Tone.line, error = Tone.red, onError = Tone.onMain,
        errorContainer = Tone.redBg, onErrorContainer = Tone.red,
        surfaceBright = Tone.raised, surfaceDim = Tone.bg, surfaceContainerLowest = Tone.bg, surfaceContainerLow = Tone.card,
        surfaceContainer = Tone.card, surfaceContainerHigh = Tone.card, surfaceContainerHighest = Tone.card
    ), content = content
)

/** Every screen is dark, so the clock and battery icons are light whatever the phone's own mode is. */
internal fun ComponentActivity.darkEdgeToEdge() {
    val clear = android.graphics.Color.TRANSPARENT
    enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
}

/** Red under 40, yellow under 60, green from there: the same limits as the cheap / fair / dear label. */
internal fun scoreColor(score: Double): Color = Math.round(score).let {  // judged as shown, so a visible 60 is green
    if (it >= FundScore.CHEAP) Tone.green else if (it >= FundScore.DEAR) Tone.yellow else Tone.red
}

/** A 0-100 score as a bar in one colour: long and green is good, short and red is bad. No score, no bar. */
@Composable
internal fun PowerBar(score: Double?, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    if (score == null) return
    val part = (score / 100).coerceIn(0.03, 1.0).toFloat()
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Tone.track)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo((score / 100).toFloat().coerceIn(0f, 1f), 0f..1f) }
    ) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().clip(RoundedCornerShape(50)).background(scoreColor(score))) }
}

/** The app's ordinary button. Always framed, so it never looks like plain text; [danger] marks deleting. */
@Composable
internal fun AppButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false,
    compact: Boolean = false, content: @Composable RowScope.() -> Unit
) {
    val ink = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    OutlinedButton(
        onClick, modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp), enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Tone.raised, contentColor = ink),
        border = BorderStroke(1.dp, if (!enabled) TAP_EDGE.copy(alpha = 0.4f) else if (danger) ink else TAP_EDGE),
        contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 14.dp, vertical = 8.dp), content = content
    )
}

/** Longer explanations live behind this button; each entry is a heading and one short text. */
@Composable
internal fun InfoButton(label: String, entries: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    AppButton({ open = true }, modifier) { Text("ⓘ $label", maxLines = 1) }
    if (open) NotesDialog(label, entries) { open = false }
}

/** A coloured outlined label that opens its notes when tapped. */
@Composable
internal fun NotesLabel(text: String, title: String, entries: List<Pair<String, String>>, color: Color) {
    var open by remember { mutableStateOf(false) }
    Text(
        "$text  ⓘ", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
        modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).border(1.5.dp, color, RoundedCornerShape(50))
            .clickable { open = true }.padding(horizontal = 14.dp, vertical = 6.dp)
    )
    if (open) NotesDialog(title, entries) { open = false }
}

@Composable
private fun NotesDialog(title: String, entries: List<Pair<String, String>>, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    confirmButton = { AppButton(onClose) { Text("ปิด") } },
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            entries.forEach { (head, body) ->
                Text(head, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text(body, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
    }
)

/** Asks before something that cannot be undone. */
@Composable
internal fun ConfirmDialog(title: String, body: String, action: String, danger: Boolean, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { AppButton({ onClose(); onConfirm() }, danger = danger) { Text(action) } },
        dismissButton = { AppButton(onClose) { Text("ยกเลิก") } },
        title = { Text(title) }, text = { Text(body) }
    )
}

/** Which version is installed, and whether GitHub has a newer APK. */
internal object AppUpdate {
    data class Release(val number: Int, val url: String)
    private const val REPO = "Artfart111/tree"

    fun versionName(c: Context): String =
        runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"

    private fun installed(c: Context): Int = versionName(c).substringAfterLast('.').toIntOrNull() ?: Int.MAX_VALUE

    /** The newer release or null. Asks GitHub at most once an hour and stays quiet when offline. */
    suspend fun newer(c: Context): Release? = withContext(Dispatchers.IO) {
        val store = c.applicationContext.getSharedPreferences("app_update", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - store.getLong("checked", 0L) > 3_600_000L) runCatching {
            val link = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            link.connectTimeout = 8000
            link.readTimeout = 8000
            link.setRequestProperty("Accept", "application/vnd.github+json")
            val data = try { JSONObject(link.inputStream.bufferedReader().use { it.readText() }) } finally { link.disconnect() }
            val number = data.getString("tag_name").substringAfterLast('.').toInt()
            val assets = data.getJSONArray("assets")
            val url = (0 until assets.length()).map { assets.getJSONObject(it).getString("browser_download_url") }
                .first { it.endsWith(".apk") && it.startsWith("https://github.com/$REPO/") }
            store.edit().putLong("checked", System.currentTimeMillis()).putInt("number", number).putString("url", url).apply()
        }
        val url = store.getString("url", null)
        val number = store.getInt("number", 0)
        if (url != null && number > installed(c)) Release(number, url) else null
    }

    fun open(c: Context, r: Release) {
        runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) }
    }
}
