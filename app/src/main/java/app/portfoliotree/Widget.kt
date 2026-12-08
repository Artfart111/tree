package app.portfoliotree

import android.content.Context
import android.content.Intent
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

class TreeWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = Store.update(context) { it }
        val bmp = withContext(Dispatchers.Default) { renderWidgetBitmap(s, 600, 600) }
        val pct = Logic.dayChange(s).second
        val desc = "ต้นไม้พอร์ต มูลค่า " + String.format(Locale.US, "%.2f", Logic.total(s)) +
            " ดอลลาร์ เปลี่ยนแปลง " + String.format(Locale.US, "%.2f", pct) + " เปอร์เซ็นต์ ผลสุก " + Logic.ripeCount(s) + " ลูก"
        provideContent {
            Box(modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(Intent(context, MainActivity::class.java)))) {
                Image(
                    provider = ImageProvider(bmp),
                    contentDescription = desc,
                    modifier = GlanceModifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

class TreeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TreeWidget()
}
