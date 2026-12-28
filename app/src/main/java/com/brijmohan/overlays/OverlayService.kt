package com.brijmohan.overlays

import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.IBinder
import android.view.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

class OverlayService : Service() {
    companion object { var running = false; var moving = false; var current: OverlayService? = null }
    private var full = false
    private var attached = false
    private val prefs by lazy { getSharedPreferences("m", MODE_PRIVATE) }
    private lateinit var wm: WindowManager
    private lateinit var player: ExoPlayer
    private lateinit var view: TextureView
    private lateinit var lp: WindowManager.LayoutParams
    private var renderer: AlphaRenderer? = null
    private var aspect = 1f

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) player.pause() else player.play()
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        moving = false
        running = true
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("o", "Overlay", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notification())

        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(v: VideoSize) {
                    if (v.width == 0) return
                    aspect = v.height / (v.width / 2f)
                    renderer?.videoSize(v.width, v.height)
                    resize()
                }
            })
        }
        attach()
        current = this
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
    }

    private fun wantsFull() = prefs.getBoolean("full", false) && FullOpacityService.instance != null

    private fun attach() {
        full = wantsFull()
        val host: Context = if (full) FullOpacityService.instance!! else this
        wm = host.getSystemService(WindowManager::class.java)
        val type = if (full) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        view = TextureView(host).apply { isOpaque = false }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                renderer = AlphaRenderer(s, w, h) { input -> player.setVideoSurface(input) }
            }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { renderer?.resize(w, h) }
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
                player.clearVideoSurface()
                renderer?.release()
                renderer = null
                return false // renderer releases it
            }
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }

        lp = WindowManager.LayoutParams(1, 1, type, 0, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        applyMode()
        resize(false)
        drag()
        attached = runCatching { wm.addView(view, lp) }.isSuccess
        if (!attached) stopSelf()
    }

    private fun detach() {
        if (attached) runCatching { wm.removeViewImmediate(view) }
        attached = false
    }

    /** Moves the overlay to the right kind of window when the mode changes. */
    fun sync() {
        if (full == wantsFull()) return
        detach()
        if (!wantsFull() && !android.provider.Settings.canDrawOverlays(this)) stopSelf() else attach()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        sync()
        when (i?.action) {
            "move" -> { moving = !moving; applyMode(); wm.updateViewLayout(view, lp) }
            "next" -> {
                val c = clips()
                if (c.isNotEmpty()) {
                    val n = c.indexOfFirst { it.name == prefs.getString("clip", null) }
                    prefs.edit().putString("clip", c[(n + 1) % c.size].name).apply()
                    load()
                }
            }
            "place" -> resize()
            "stop" -> { stopSelf(); return START_NOT_STICKY }
            else -> { load(); resize() }
        }
        getSystemService(NotificationManager::class.java).notify(1, notification())
        return START_STICKY
    }

    private fun clips() = File(filesDir, "clips").listFiles().orEmpty().sortedBy { it.name }

    private fun load() {
        val c = clips()
        val f = c.find { it.name == prefs.getString("clip", null) } ?: c.firstOrNull() ?: run { stopSelf(); return }
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
        player.prepare()
        player.play()
    }

    private fun resize(update: Boolean = true) {
        lp.width = resources.displayMetrics.widthPixels * prefs.getInt("size", 35) / 100
        lp.height = (lp.width * aspect).toInt()
        lp.x = (prefs.getFloat("px", 0f) * spanX()).toInt()
        lp.y = (prefs.getFloat("py", 0.7f) * spanY()).toInt()
        if (update) wm.updateViewLayout(view, lp)
    }

    private fun spanX() = maxOf(1, resources.displayMetrics.widthPixels - lp.width)
    private fun spanY() = maxOf(1, resources.displayMetrics.heightPixels - lp.height)

    override fun onConfigurationChanged(c: android.content.res.Configuration) { resize() }

    private fun applyMode() {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.flags = if (moving) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        // Android 12+ only passes touches through if opacity is at most 0.8
        lp.alpha = if (moving || full) 1f else 0.8f
    }

    private fun drag() {
        var dx = 0f
        var dy = 0f
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = lp.x - e.rawX; dy = lp.y - e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (e.rawX + dx).toInt(); lp.y = (e.rawY + dy).toInt()
                    wm.updateViewLayout(view, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (lp.x < 80) lp.x = 0 else if (lp.x > spanX() - 80) lp.x = spanX()
                    wm.updateViewLayout(view, lp)
                    prefs.edit().putFloat("px", (lp.x.toFloat() / spanX()).coerceIn(0f, 1f))
                        .putFloat("py", (lp.y.toFloat() / spanY()).coerceIn(0f, 1f)).apply()
                }
            }
            true
        }
    }

    private fun notification(): Notification {
        fun action(label: String, a: String) = Notification.Action.Builder(
            null, label,
            PendingIntent.getService(this, a.hashCode(), Intent(this, OverlayService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        ).build()
        return Notification.Builder(this, "o")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(if (moving) "Move mode: drag the mascot" else "Mascot is running")
            .setOngoing(true)
            .addAction(action(if (moving) "Lock" else "Move", "move"))
            .addAction(action("Next", "next"))
            .addAction(action("Stop", "stop"))
            .build()
    }

    override fun onDestroy() {
        running = false
        unregisterReceiver(screenReceiver)
        current = null
        detach()
        player.release()
        super.onDestroy()
    }
}
