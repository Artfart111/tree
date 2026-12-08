package app.portfoliotree

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.sin

/** Live wallpaper: the same sky, tree, birds and squirrel as the app, animated in real time behind the home screen. */
class TreeWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = TreeEngine()

    inner class TreeEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val scope = CanvasDrawScope()
        private var visible = false
        private var w = 0
        private var h = 0
        private var state: AppState = AppState()
        private var loadedAt = 0L
        private val t0 = SystemClock.uptimeMillis()
        private val tick = object : Runnable {
            override fun run() { draw(); if (visible) handler.postDelayed(this, 33) }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            w = width; h = height
            draw()
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            handler.removeCallbacks(tick)
            if (v) handler.post(tick)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(tick)
        }

        private fun draw() {
            if (w == 0 || h == 0) return
            val now = SystemClock.uptimeMillis()
            if (now - loadedAt > 5000L) {
                state = Store.load(applicationContext)
                loadedAt = now
            }
            val s = state
            val sec = (now - t0) / 1000f
            val pct = Logic.dayChange(s).second
            val m = Logic.mood(pct)
            val mood = MOODS[m]
            val slow = (sec % 60f) / 60f
            val fast = (sec % 0.9f) / 0.9f
            val sway = 0.3f + 0.7f * sin(sec * 2f * PI.toFloat() / (mood.swayMs / 500f))
            val pulse = 1.09f + 0.09f * sin(sec * 2f * PI.toFloat() / 1.3f)
            val lift = 0.2f
            val holder = surfaceHolder
            val c = try { holder.lockHardwareCanvas() } catch (e: Exception) { try { holder.lockCanvas() } catch (e2: Exception) { null } } ?: return
            try {
                scope.draw(Density(1f), LayoutDirection.Ltr, Canvas(c), Size(w.toFloat(), h.toFloat())) {
                    drawSky(m, fast, slow, lift)
                    drawTree(s, pulse, sway * mood.swayDeg, 0f, lift, slow)
                }
            } finally {
                holder.unlockCanvasAndPost(c)
            }
        }
    }
}
