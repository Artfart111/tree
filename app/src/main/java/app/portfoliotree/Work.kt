package app.portfoliotree

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class PortfolioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AlphaVantage.init(this)
        val req = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, req)
        FundScanner.schedule(this)
    }
}

/** Runs about every 6 hours: refreshes stale data, updates the widget, and notifies when new fruit is ripe. */
class SyncWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Sync.refresh(ctx, 30 * 60_000L)
        val s = Store.update(ctx) { it }
        TreeWidget.update(ctx)
        val ripe = Logic.ripeCount(s)
        if (ripe > s.ripeNotified) notifyRipe(ctx, ripe)
        if (ripe != s.ripeNotified) Store.update(ctx) { it.copy(ripeNotified = ripe) }
        return Result.success()
    }
}

private fun notifyRipe(ctx: Context, ripe: Int) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(NotificationChannel("ripe", "ผลปันผลสุก", NotificationManager.IMPORTANCE_DEFAULT))
    val pi = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val n = NotificationCompat.Builder(ctx, "ripe")
        .setSmallIcon(android.R.drawable.star_on)
        .setContentTitle("ผลปันผลสุกแล้ว")
        .setContentText("มี $ripe ลูกพร้อมเก็บเกี่ยวบนต้นไม้ของคุณ")
        .setContentIntent(pi)
        .setAutoCancel(true)
        .build()
    nm.notify(1, n)
}
