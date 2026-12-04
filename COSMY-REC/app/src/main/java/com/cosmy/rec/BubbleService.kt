package com.cosmy.rec

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

/** Bolha flutuante sobre apps e jogos. Só desenha 1 imagem pequena; o timer só roda com o painel aberto. */
class BubbleService : Service() {
    companion object {
        var instance: BubbleService? = null
        const val A_REFRESH = "com.cosmy.rec.REFRESH"
        const val A_CLOSE = "com.cosmy.rec.CLOSE_BUBBLE"
        const val CH = "cosmy_bubble"
        const val ID = 2
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var bubble: ImageView
    private lateinit var panel: LinearLayout
    private lateinit var timerTv: TextView
    private lateinit var btnMain: TextView
    private lateinit var btnStop: TextView
    private lateinit var btnShot: TextView
    private lateinit var btnMini: TextView
    private lateinit var btnClose: TextView
    private val main = Handler(Looper.getMainLooper())
    private var expanded = false
    private var mini = false
    private var transient = false
    private var attached = false
    private lateinit var prefs: Prefs

    private val ticker = object : Runnable {
        override fun run() {
            if (!expanded) return
            updateTimer()
            main.postDelayed(this, 1000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Bolha flutuante", NotificationManager.IMPORTANCE_MIN))
        val close = PendingIntent.getService(this, 0, Intent(this, BubbleService::class.java).setAction(A_CLOSE), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("COSMY REC").setContentText("Bolha flutuante ativa").setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Fechar bolha", close).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, n)

        if (!Settings.canDrawOverlays(this)) { prefs.sp.edit().putBoolean("bubbleOn", false).apply(); stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        build()
        RecState.listeners["bubble"] = { main.post { refresh() } }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            A_CLOSE -> { stopSelf() }
            A_REFRESH -> if (attached) { applyStyle(); refresh() }
        }
        return START_NOT_STICKY
    }

    fun setHidden(h: Boolean) {
        main.post {
            transient = h
            if (attached) root.visibility = if (h) View.INVISIBLE else View.VISIBLE
        }
    }

    private fun btn(t: String): TextView = TextView(this).apply {
        text = t; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(0xFF8B5CF6.toInt()); cornerRadius = dp(12).toFloat() }
    }

    private fun build() {
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = prefs.bx; lp.y = prefs.by

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bubble = ImageView(this).apply {
            setImageBitmap(Img.get(this@BubbleService, R.drawable.cosmy_hero, 4))
            scaleType = ImageView.ScaleType.CENTER_CROP
            ovalClip()
        }
        root.addView(bubble, LinearLayout.LayoutParams(dp(48), dp(48)))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF0140C26.toInt()); cornerRadius = dp(16).toFloat(); setStroke(dp(1), 0xFF8B5CF6.toInt())
            }
            visibility = View.GONE
        }
        timerTv = TextView(this).apply { textSize = 15f; setSingleLine(true); minWidth = dp(200); gravity = Gravity.CENTER; setTextColor(Color.WHITE); typeface = android.graphics.Typeface.DEFAULT_BOLD }
        panel.addView(timerTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnMain = btn("⏺"); btnStop = btn("⏹"); btnShot = btn("📷"); btnMini = btn("–"); btnClose = btn("✕")
        for (b in listOf(btnMain, btnStop, btnShot, btnMini, btnClose)) row.addView(b, LinearLayout.LayoutParams(dp(38), dp(38)).apply { setMargins(dp(3), dp(6), dp(3), dp(2)) })
        panel.addView(row)
        root.addView(panel)

        btnMain.setOnClickListener {
            when (RecState.s) {
                RecState.S.IDLE -> { collapse(); startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                RecState.S.RECORDING -> act(RecorderService.A_PAUSE)
                RecState.S.PAUSED -> act(RecorderService.A_RESUME)
            }
        }
        btnStop.setOnClickListener { act(RecorderService.A_STOP) }
        btnShot.setOnClickListener {
            collapse()
            if (RecState.s != RecState.S.IDLE) act(RecorderService.A_SHOT)
            else {
                setHidden(true)
                startActivity(Intent(this, ProjectionActivity::class.java).putExtra("mode", "shot").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        btnMini.setOnClickListener { collapse(); mini = true; applyStyle() }
        btnClose.setOnClickListener {
            prefs.sp.edit().putBoolean("bubbleOn", false).apply()
            stopSelf()
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        bubble.setOnTouchListener(object : View.OnTouchListener {
            var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val mx = e.rawX - dx; val my = e.rawY - dy
                        if (!moved && hypot(mx, my) > slop) moved = true
                        if (moved) { lp.x = sx + mx.toInt(); lp.y = sy + my.toInt(); wm.updateViewLayout(root, lp) }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onTap() else { prefs.bx = lp.x; prefs.by = lp.y }
                    }
                }
                return true
            }
        })
        wm.addView(root, lp)
        attached = true
        applyStyle()
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun onTap() {
        if (mini) { mini = false; applyStyle(); return }
        expanded = !expanded
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        main.removeCallbacks(ticker)
        if (expanded) { updateTimer(); main.postDelayed(ticker, 1000) }
        refresh()
    }

    private fun collapse() {
        expanded = false
        panel.visibility = View.GONE
        main.removeCallbacks(ticker)
    }

    private fun applyStyle() {
        prefs = Prefs(this)
        val size = when { mini -> dp(20); prefs.bubbleCompact -> dp(34); else -> dp(48) }
        bubble.layoutParams = LinearLayout.LayoutParams(size, size)
        root.alpha = if (mini) 0.35f else prefs.bubbleAlpha / 100f
        if (mini) collapse()
        root.requestLayout()
        wm.updateViewLayout(root, lp)
    }

    private fun updateTimer() {
        timerTv.text = when (RecState.s) {
            RecState.S.IDLE -> "Pronto"
            RecState.S.RECORDING -> "● " + fmtTime(RecState.elapsed())
            RecState.S.PAUSED -> "⏸ " + fmtTime(RecState.elapsed())
        }
    }

    private fun refresh() {
        if (!attached) return
        val st = RecState.s
        btnMain.text = when (st) { RecState.S.IDLE -> "⏺"; RecState.S.RECORDING -> "⏸"; RecState.S.PAUSED -> "▶" }
        btnStop.visibility = if (st == RecState.S.IDLE) View.GONE else View.VISIBLE
        val ring = when (st) { RecState.S.RECORDING -> 0xFFEF4444.toInt(); RecState.S.PAUSED -> 0xFFF59E0B.toInt(); else -> 0xFF8B5CF6.toInt() }
        bubble.foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(3), ring) }
        updateTimer()
    }

    private fun act(a: String) {
        startService(Intent(this, RecorderService::class.java).setAction(a))
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        RecState.listeners.remove("bubble")
        if (attached) { try { wm.removeView(root) } catch (e: Exception) { } }
        attached = false
        instance = null
        super.onDestroy()
    }
}
