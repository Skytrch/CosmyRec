package com.cosmy.rec

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import kotlin.math.max

class RecorderService : Service() {
    companion object {
        const val A_START = "com.cosmy.rec.START"
        const val A_PAUSE = "com.cosmy.rec.PAUSE"
        const val A_RESUME = "com.cosmy.rec.RESUME"
        const val A_STOP = "com.cosmy.rec.STOP"
        const val A_SHOT = "com.cosmy.rec.SHOT"
        const val X_CODE = "code"
        const val X_DATA = "data"
        const val CH = "cosmy_rec"
        const val ID = 1
    }

    private val main = Handler(Looper.getMainLooper())
    private var proj: MediaProjection? = null
    private var rec: Recorder? = null
    private var target: Output.Target? = null
    private var starting = false
    private var lowWarned = false
    private var thermalWarned = false
    private var thermalL: PowerManager.OnThermalStatusChangedListener? = null
    private var cfgNow: RecCfg? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Gravação de tela", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            A_START -> start(i)
            A_PAUSE -> pause()
            A_RESUME -> resume()
            A_STOP -> stop()
            A_SHOT -> shot(i)
            else -> if (RecState.s == RecState.S.IDLE && !starting) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun toast(m: String) = main.post { Toast.makeText(applicationContext, m, Toast.LENGTH_LONG).show() }

    private fun pi(action: String, req: Int): PendingIntent =
        PendingIntent.getService(this, req, Intent(this, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    @Suppress("DEPRECATION")
    private fun notif(paused: Boolean, text: String? = null): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("COSMY REC")
            .setContentText(text ?: if (paused) "Gravação pausada" else "Gravando a tela")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(!paused && RecState.s != RecState.S.IDLE)
            .setWhen(System.currentTimeMillis() - RecState.elapsed())
        if (RecState.s != RecState.S.IDLE) {
            if (paused) b.addAction(android.R.drawable.ic_media_play, "Continuar", pi(A_RESUME, 1))
            else b.addAction(android.R.drawable.ic_media_pause, "Pausar", pi(A_PAUSE, 2))
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Parar", pi(A_STOP, 3))
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    private fun goForeground(mic: Boolean) {
        val n = notif(false, "Preparando…")
        if (Build.VERSION.SDK_INT >= 29) {
            var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (mic && Build.VERSION.SDK_INT >= 30) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(ID, n, t)
        } else startForeground(ID, n)
    }

    private fun micWanted(p: Prefs) = p.audio == "mic" || p.audio == "both"
    private fun micGranted() = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun dataOf(i: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(X_DATA, Intent::class.java) else i.getParcelableExtra(X_DATA)

    // ---------------------------------------------------------------- gravação
    private fun start(i: Intent) {
        val p = Prefs(this)
        goForeground(micWanted(p) && micGranted())
        if (RecState.s != RecState.S.IDLE || starting || RecState.finishing) return
        starting = true
        val res = SmartEngine.resolve(this, p)
        if (res.error != null) { toast("Não foi possível gravar: ${res.error}"); abort(); return }
        if (micWanted(p) && !micGranted()) { toast("Permissão do microfone necessária."); abort(); return }
        val code = i.getIntExtra(X_CODE, 0)
        val data = dataOf(i)
        if (data == null) { abort(); return }
        main.postDelayed({ begin(code, data, res) }, 350) // deixa o diálogo do sistema sumir antes de capturar
    }

    private fun begin(code: Int, data: Intent, res: SmartEngine.Resolved) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val pr = mpm.getMediaProjection(code, data)
            pr.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { stop() } }
            }, main)
            proj = pr
            val d = SmartEngine.dims(this, res.cfg.res, SmartEngine.mime(res.cfg.codec))
            val t = Output.openVideo(this)
            target = t
            val r = Recorder(this, pr, res.cfg, d.w, d.h, resources.displayMetrics.densityDpi, t)
            r.start()
            rec = r
            cfgNow = res.cfg
            RecState.recorder = r
            RecState.kbpsTotal = res.cfg.kbps + (if (res.cfg.audio == "none") 0 else res.cfg.audioKbps)
            RecState.startMs = SystemClock.elapsedRealtime()
            RecState.pausedMs = 0
            RecState.s = RecState.S.RECORDING
            starting = false
            lowWarned = false
            thermalWarned = false
            getSystemService(NotificationManager::class.java).notify(ID, notif(false))
            main.postDelayed(tick, 2000)
            watchThermal(true)
            RecState.changed()
            res.notes.forEach { toast(it) }
        } catch (e: Exception) {
            toast("Falha ao iniciar a gravação: ${e.message}")
            fail()
        }
    }

    private fun fail() {
        try { rec?.stop() } catch (e: Exception) { }
        target?.let { Output.finishVideo(this, it, false) }
        abort()
    }

    private fun abort() {
        starting = false
        rec = null; target = null
        RecState.recorder = null
        RecState.s = RecState.S.IDLE
        try { proj?.stop() } catch (e: Exception) { }
        proj = null
        watchThermal(false)
        RecState.changed()
        BubbleService.instance?.setHidden(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (RecState.s == RecState.S.IDLE) return
            val free = Storage.free()
            val need = max(60L shl 20, RecState.kbpsTotal * 125L * 10) // ~10 s de dados
            if (free < need) {
                toast("Espaço insuficiente. Gravação finalizada com segurança.")
                stop()
                return
            }
            if (free < max(300L shl 20, need * 3) && !lowWarned) {
                lowWarned = true
                toast("Pouco espaço livre: restam ${fmtBytes(free)}.")
            }
            main.postDelayed(this, 2000)
        }
    }

    private fun watchThermal(on: Boolean) {
        if (Build.VERSION.SDK_INT < 29) return
        val pm = getSystemService(PowerManager::class.java)
        if (on) {
            val l = PowerManager.OnThermalStatusChangedListener { s ->
                RecState.thermal = s
                if (s >= PowerManager.THERMAL_STATUS_SEVERE && !thermalWarned) {
                    thermalWarned = true
                    toast("Aparelho superaquecendo: considere um perfil mais leve.")
                }
            }
            thermalL = l
            pm.addThermalStatusListener(l)
        } else {
            thermalL?.let { pm.removeThermalStatusListener(it) }
            thermalL = null
        }
    }

    private fun pause() {
        val r = rec ?: return
        if (RecState.s != RecState.S.RECORDING) return
        r.pause()
        RecState.pauseAt = SystemClock.elapsedRealtime()
        RecState.s = RecState.S.PAUSED
        getSystemService(NotificationManager::class.java).notify(ID, notif(true))
        RecState.changed()
    }

    private fun resume() {
        val r = rec ?: return
        if (RecState.s != RecState.S.PAUSED) return
        RecState.pausedMs += SystemClock.elapsedRealtime() - RecState.pauseAt
        r.resume()
        RecState.s = RecState.S.RECORDING
        getSystemService(NotificationManager::class.java).notify(ID, notif(false))
        RecState.changed()
    }

    private fun stop() {
        val r = rec
        if (r == null) { if (!starting && !RecState.finishing) abort(); return }
        if (RecState.finishing) return
        RecState.finishing = true
        main.removeCallbacks(tick)
        val cfg = cfgNow
        RecState.s = RecState.S.IDLE
        RecState.recorder = null
        rec = null
        RecState.changed()
        val t = target
        Thread {
            var ok = true
            try { r.stop() } catch (e: Exception) { ok = false }
            if (t != null) {
                try { Output.finishVideo(this, t, ok && r.bytes > 0) } catch (e: Exception) { }
                if (cfg != null) Prefs(this).putMeta(t.name, cfg.fps, cfg.kbps)
            }
            main.post {
                try { proj?.stop() } catch (e: Exception) { }
                proj = null
                target = null
                watchThermal(false)
                toast(if (ok) "Gravação salva em Filmes/COSMY REC" else "A gravação terminou com erros; verifique o arquivo.")
                RecState.finishing = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    // ---------------------------------------------------------------- screenshot
    private fun shot(i: Intent?) {
        val p = Prefs(this)
        if (RecState.s != RecState.S.IDLE) {
            val r = rec ?: return
            BubbleService.instance?.setHidden(true)
            main.postDelayed({
                Thread {
                    val bmp = try { r.grabFrame() } catch (e: Exception) { null }
                    main.post { BubbleService.instance?.setHidden(false) }
                    saveShot(bmp, p)
                }.start()
            }, 250)
            return
        }
        goForeground(false)
        val data = i?.let { dataOf(it) }
        val code = i?.getIntExtra(X_CODE, 0) ?: 0
        if (data == null) { endShot(); return }
        main.postDelayed({
            Thread {
                var bmp: Bitmap? = null
                try {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val pr = mpm.getMediaProjection(code, data)
                    pr.registerCallback(object : MediaProjection.Callback() {}, main)
                    val (nw, nh) = SmartEngine.nativeSize(this)
                    bmp = Shot.capture(pr, nw, nh, resources.displayMetrics.densityDpi)
                    pr.stop()
                } catch (e: Exception) { }
                saveShot(bmp, p)
                main.post { endShot() }
            }.start()
        }, 450)
    }

    private fun endShot() {
        BubbleService.instance?.setHidden(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun saveShot(bmp: Bitmap?, p: Prefs) {
        if (bmp == null) { toast("Não foi possível capturar a tela agora."); return }
        try {
            val uri = Output.saveShot(this, bmp, p.shotFmt)
            toast(if (uri != null) "Captura salva em Imagens/COSMY REC" else "Falha ao salvar a captura.")
        } catch (e: Exception) { toast("Falha ao salvar a captura: ${e.message}") }
        bmp.recycle()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
