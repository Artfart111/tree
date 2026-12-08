package app.portfoliotree

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Home-screen widget: a looping flip of pre-drawn frames (sway, drifting clouds, a passing bird). */
object TreeWidget {
    private const val FRAMES = 10
    private val IDS = intArrayOf(R.id.f0, R.id.f1, R.id.f2, R.id.f3, R.id.f4, R.id.f5, R.id.f6, R.id.f7, R.id.f8, R.id.f9)

    suspend fun update(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, TreeWidgetReceiver::class.java))
        if (ids.isEmpty()) return
        val s = Store.update(ctx) { it }
        val dm = ctx.resources.displayMetrics
        val budget = dm.widthPixels.toDouble() * dm.heightPixels * 4.0 * 1.5 * 0.6
        val size = Math.sqrt(budget / (4.0 * FRAMES)).toInt().coerceIn(320, 560)
        val frames = withContext(Dispatchers.Default) { (0 until FRAMES).map { renderWidgetFrame(s, size, it, FRAMES) } }
        val pct = Logic.dayChange(s).second
        val desc = "ต้นไม้พอร์ต มูลค่า " + usd0(Logic.total(s)) + " เปลี่ยนแปลง " +
            String.format(Locale.US, "%.2f", pct) + " เปอร์เซ็นต์ ผลสุก " + Logic.ripeCount(s) + " ลูก"
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val rv = RemoteViews(ctx.packageName, R.layout.widget_tree)
        frames.forEachIndexed { i, bmp -> rv.setImageViewBitmap(IDS[i], bmp) }
        rv.setContentDescription(R.id.root, desc)
        rv.setOnClickPendingIntent(R.id.root, open)
        rv.setOnClickPendingIntent(R.id.flipper, open)
        for (id in ids) mgr.updateAppWidget(id, rv)
    }
}

class TreeWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        redraw(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, newOptions: android.os.Bundle?) {
        redraw(context)
    }

    private fun redraw(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { TreeWidget.update(context) } finally { pending.finish() }
        }
    }
}
