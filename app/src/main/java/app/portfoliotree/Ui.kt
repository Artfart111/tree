package app.portfoliotree

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Outline of everything that can be tapped, on every screen. */
internal val TAP_EDGE = Color(0xFF9AA3AF)

/** For screens that are always light: dark clock and battery icons even when the phone itself is in dark mode. */
internal fun ComponentActivity.lightEdgeToEdge() {
    val clear = android.graphics.Color.TRANSPARENT
    enableEdgeToEdge(SystemBarStyle.light(clear, clear), SystemBarStyle.light(clear, clear))
}

/** The app's ordinary button. Always framed, so it never looks like plain text; [danger] marks deleting. */
@Composable
internal fun AppButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false,
    compact: Boolean = false, content: @Composable RowScope.() -> Unit
) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val ink = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    OutlinedButton(
        onClick, modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp), enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = if (light) Color.White else Color.Transparent, contentColor = ink),
        border = BorderStroke(1.dp, if (!enabled) TAP_EDGE.copy(alpha = 0.4f) else if (danger) ink else TAP_EDGE),
        contentPadding = PaddingValues(horizontal = if (compact) 10.dp else 14.dp, vertical = 8.dp), content = content
    )
}

/** Longer explanations live behind this button; each entry is a heading and one short text. */
@Composable
internal fun InfoButton(label: String, entries: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    AppButton({ open = true }, modifier) { Text("ⓘ $label", maxLines = 1) }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { AppButton({ open = false }) { Text("ปิด") } },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                entries.forEach { (head, body) ->
                    Text(head, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                    Text(body, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
    )
}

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
