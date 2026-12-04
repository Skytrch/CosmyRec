package com.cosmy.rec

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var p: Prefs
    private lateinit var pal: Pal
    private val h = Handler(Looper.getMainLooper())
    private var monTv: TextView? = null
    private var timeTv: TextView? = null
    private var sv: ScrollView? = null
    private var scrollY0 = 0
    private var cur: SmartEngine.Resolved? = null
    private var lastFrames = 0L
    private var lastT = 0L
    private var realFps = -1

    private val ticker = object : Runnable {
        override fun run() { live(); h.postDelayed(this, 1000) }
    }

    override fun onResume() {
        super.onResume()
        RecState.listeners["main"] = { h.post { render() } }
        render()
        h.postDelayed(ticker, 1000)
    }

    override fun onPause() {
        h.removeCallbacks(ticker)
        RecState.listeners.remove("main")
        sv?.let { scrollY0 = it.scrollY }
        super.onPause()
    }

    override fun onStop() { Img.clear(); super.onStop() }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun render() {
        p = Prefs(this); pal = palOf(this)
        sv?.let { scrollY0 = it.scrollY }
        val res = SmartEngine.resolve(this, p)
        cur = res
        val st = RecState.s
        val scroll = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        val col = vbox().apply { setPadding(dp(16), dp(6), dp(16), dp(28)) }
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))

        // ------------------------------------------------ cabeçalho (suas imagens)
        val head = FrameLayout(this).apply { roundClip(dp(22).toFloat()) }
        head.addView(ImageView(this).apply { setImageBitmap(Img.get(this@MainActivity, R.drawable.cosmy_bg, 1)); scaleType = ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(MATCH, MATCH))
        head.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x44000000, 0xCC07040F.toInt()))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        val hrow = hbox().apply { setPadding(dp(18), dp(10), dp(18), dp(10)) }
        hrow.addView(ImageView(this).apply {
            setImageBitmap(Img.get(this@MainActivity, R.drawable.cosmy_hero, 3)); scaleType = ImageView.ScaleType.CENTER_CROP; ovalClip()
            foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(2), pal.accent2) }
        }, lpv(dp(68), dp(68)))
        val tcol = vbox()
        tcol.addView(tv("COSMY REC", 26f, Color.WHITE, true).apply { letterSpacing = 0.1f })
        tcol.addView(tv("Gravador de tela inteligente", 13f, 0xFFD8C7FF.toInt()))
        hrow.addView(tcol, lpv(WRAP, WRAP, 0f, dp(14), 0, 0, 0))
        head.addView(hrow, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.BOTTOM or Gravity.START).apply { gravity = Gravity.BOTTOM })
        col.addView(head, lpv(MATCH, dp(150)))

        // ------------------------------------------------ botão principal
        val wrap = vbox().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val recording = st != RecState.S.IDLE
        val big = TextView(this).apply {
            text = if (recording) "■\nPARAR" else "●\nGRAVAR"
            gravity = Gravity.CENTER; textSize = 17f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(70).toFloat(); setGradientCenter(0.5f, 0.4f)
                colors = if (recording) intArrayOf(0xFFFCA5A5.toInt(), 0xFFEF4444.toInt(), 0xFF7F1D1D.toInt())
                else intArrayOf(pal.accent2, pal.accent, 0xFF4C1D95.toInt())
            }
            elevation = dp(10).toFloat()
            if (Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = if (recording) pal.danger else pal.accent
            setOnClickListener {
                if (RecState.s == RecState.S.IDLE) startActivity(Intent(this@MainActivity, ProjectionActivity::class.java))
                else startService(Intent(this@MainActivity, RecorderService::class.java).setAction(RecorderService.A_STOP))
            }
        }
        wrap.addView(big, lpv(dp(124), dp(124), 0f, 0, dp(20), 0, 0))
        timeTv = tv("", 18f, pal.text, true).apply { gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE }
        wrap.addView(timeTv, lpv(WRAP, WRAP, 0f, 0, dp(14), 0, 0))
        if (recording) {
            wrap.addView(pill(pal, if (st == RecState.S.PAUSED) "▶  CONTINUAR" else "⏸  PAUSAR", false) {
                startService(Intent(this, RecorderService::class.java).setAction(if (RecState.s == RecState.S.PAUSED) RecorderService.A_RESUME else RecorderService.A_PAUSE))
            }, lpv(WRAP, WRAP, 0f, 0, dp(10), 0, 0))
        }
        col.addView(wrap, lpv(MATCH, WRAP))

        // ------------------------------------------------ modo + perfil
        val c1 = card(pal)
        c1.addView(tv("COSMY SMART ENGINE", 11f, pal.accent2, true).apply { letterSpacing = 0.12f })
        val seg = hbox().apply { }
        seg.addView(pill(pal, "AUTOMÁTICO", p.auto) { setAuto(true) }, lpv(0, WRAP, 1f, 0, dp(10), dp(5), 0))
        seg.addView(pill(pal, "MANUAL", !p.auto) { setAuto(false) }, lpv(0, WRAP, 1f, dp(5), dp(10), 0, 0))
        c1.addView(seg)
        val profs = Profile.values()
        for (row in 0..1) {
            val r = hbox()
            for (k in 0..1) {
                val pr = profs[row * 2 + k]
                val label = pr.label + if (p.auto && pr == res.profile) " ★" else ""
                r.addView(pill(pal, label, pr == res.profile) { pickProfile(pr) }, lpv(0, WRAP, 1f, if (k == 1) dp(5) else 0, dp(10), if (k == 0) dp(5) else 0, 0))
            }
            c1.addView(r)
        }
        c1.addView(tv(
            "Perfil em uso: ${res.profile.label} — " + if (p.auto) "escolhido automaticamente para este aparelho." else "selecionado por você.",
            13f, pal.text, true
        ), lpv(MATCH, WRAP, 0f, 0, dp(12), 0, 0))
        c1.addView(tv(res.profile.desc, 12f, pal.dim), lpv(MATCH, WRAP, 0f, 0, dp(2), 0, 0))
        res.notes.forEach { c1.addView(tv("⚠ $it", 12f, pal.warn), lpv(MATCH, WRAP, 0f, 0, dp(6), 0, 0)) }
        res.error?.let { c1.addView(tv("✕ $it", 12f, pal.danger, true), lpv(MATCH, WRAP, 0f, 0, dp(6), 0, 0)) }
        col.addView(c1, lpv(MATCH, WRAP, 0f, 0, dp(16), 0, 0))

        // ------------------------------------------------ qualidade
        val c2 = card(pal)
        c2.addView(tv("QUALIDADE DE GRAVAÇÃO" + if (p.auto) "  ·  automática" else "", 11f, pal.accent2, true).apply { letterSpacing = 0.12f })
        val cfg = res.cfg
        val r1 = hbox()
        r1.addView(tile("Resolução", "${cfg.res}p") { pickRes() }, lpv(0, WRAP, 1f, 0, dp(10), dp(4), 0))
        r1.addView(tile("FPS", "${cfg.fps}") { pickFps() }, lpv(0, WRAP, 1f, dp(4), dp(10), dp(4), 0))
        r1.addView(tile("Bitrate", "${cfg.kbps / 1000.0}".removeSuffix(".0") + " Mbps") { pickBitrate() }, lpv(0, WRAP, 1f, dp(4), dp(10), 0, 0))
        c2.addView(r1)
        val r2 = hbox()
        r2.addView(tile("Formato", if (cfg.codec == "hevc") "MP4 · H.265" else "MP4 · H.264") { pickCodec() }, lpv(0, WRAP, 1f, 0, dp(8), dp(4), 0))
        r2.addView(tile("Áudio", audioLabel(p.audio)) { pickAudio() }, lpv(0, WRAP, 1f, dp(4), dp(8), 0, 0))
        c2.addView(r2)
        val perMin = (cfg.kbps + (if (cfg.audio == "none") 0 else cfg.audioKbps)) * 60 / 8 * 1000L
        val free = Storage.free()
        val tot = Storage.total().coerceAtLeast(1)
        val mins = if (perMin > 0) free / perMin else 0
        c2.addView(tv("Estimativa: ≈ ${fmtBytes(perMin)} por minuto · espaço para ≈ ${if (mins >= 120) "${mins / 60} h" else "$mins min"}", 12f, pal.dim), lpv(MATCH, WRAP, 0f, 0, dp(12), 0, 0))
        val used = (1f - free.toFloat() / tot).coerceIn(0.02f, 0.98f)
        val bar = hbox()
        bar.addView(View(this).apply { background = gradShape(pal.accent, pal.accent2, dp(3).toFloat()) }, lpv(0, dp(6), used))
        bar.addView(View(this).apply { background = shape(pal.chip, dp(3).toFloat()) }, lpv(0, dp(6), 1f - used))
        c2.addView(bar, lpv(MATCH, WRAP, 0f, 0, dp(6), 0, 0))
        c2.addView(tv("Livre: ${fmtBytes(free)} de ${fmtBytes(tot)}" + if (free < (500L shl 20)) "  ⚠ pouco espaço" else "", 12f, if (free < (500L shl 20)) pal.warn else pal.dim), lpv(MATCH, WRAP, 0f, 0, dp(4), 0, 0))
        col.addView(c2, lpv(MATCH, WRAP, 0f, 0, dp(16), 0, 0))

        // ------------------------------------------------ monitor
        val c3 = card(pal)
        c3.addView(tv("COSMY SMART MONITOR", 11f, pal.accent2, true).apply { letterSpacing = 0.12f })
        monTv = tv("", 13f, pal.text).apply { setLineSpacing(0f, 1.2f) }
        c3.addView(monTv, lpv(MATCH, WRAP, 0f, 0, dp(8), 0, 0))
        col.addView(c3, lpv(MATCH, WRAP, 0f, 0, dp(16), 0, 0))

        // ------------------------------------------------ bolha
        val c4 = card(pal)
        val on = BubbleService.instance != null
        val brow = hbox()
        val bt = vbox()
        bt.addView(tv("Bolha flutuante", 15f, pal.text, true))
        bt.addView(tv("Controle a gravação por cima de apps e jogos", 12f, pal.dim))
        brow.addView(bt, lpv(0, WRAP, 1f))
        brow.addView(pill(pal, if (on) "LIGADA" else "DESLIGADA", on) { toggleBubble() })
        c4.addView(brow)
        col.addView(c4, lpv(MATCH, WRAP, 0f, 0, dp(16), 0, 0))

        // ------------------------------------------------ últimas gravações
        val c5 = card(pal)
        c5.addView(tv("ÚLTIMAS GRAVAÇÕES", 11f, pal.accent2, true).apply { letterSpacing = 0.12f })
        val last = Media.query(this, true, 3)
        if (last.isEmpty()) c5.addView(tv("Nenhuma gravação ainda.", 13f, pal.dim), lpv(MATCH, WRAP, 0f, 0, dp(8), 0, 0))
        for (it in last) {
            val line = vbox().apply { setPadding(0, dp(8), 0, dp(2)) }
            line.addView(tv(it.name, 14f, pal.text, true).apply { maxLines = 1 })
            line.addView(tv("${fmtBytes(it.size)} · ${fmtTime(it.dur)}" + (if (it.h > 0) " · ${minOf(it.w, it.h)}p" else ""), 12f, pal.dim))
            line.setOnClickListener { _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                catch (e: Exception) { toast("Nenhum app para reproduzir.") }
            }
            c5.addView(line)
        }
        val nav = hbox()
        nav.addView(pill(pal, "BIBLIOTECA", false) { startActivity(Intent(this, LibraryActivity::class.java)) }, lpv(0, WRAP, 1f, 0, dp(12), dp(4), 0))
        nav.addView(pill(pal, "📷 CAPTURAS", false) { startActivity(Intent(this, LibraryActivity::class.java).putExtra("tab", "shots")) }, lpv(0, WRAP, 1f, dp(4), dp(12), dp(4), 0))
        nav.addView(pill(pal, "⚙", false) { startActivity(Intent(this, SettingsActivity::class.java)) }, lpv(WRAP, WRAP, 0f, dp(4), dp(12), 0, 0))
        c5.addView(nav)
        col.addView(c5, lpv(MATCH, WRAP, 0f, 0, dp(16), 0, 0))

        setContentView(scroll)
        chrome(pal, scroll)
        sv = scroll
        scroll.post { scroll.scrollTo(0, scrollY0) }
        live()
    }

    // ---------------------------------------------------------------- monitor ao vivo
    private fun live() {
        val st = RecState.s
        val rec = RecState.recorder
        val r = cur ?: return
        timeTv?.text = when (st) {
            RecState.S.IDLE -> "Pronto para gravar"
            RecState.S.RECORDING -> "● " + fmtTime(RecState.elapsed())
            RecState.S.PAUSED -> "⏸ " + fmtTime(RecState.elapsed()) + "  PAUSADO"
        }
        if (rec != null && st == RecState.S.RECORDING) {
            val now = SystemClock.elapsedRealtime()
            val f = rec.frames.get()
            if (lastT > 0 && now > lastT) realFps = ((f - lastFrames) * 1000f / (now - lastT)).roundToInt()
            lastT = now; lastFrames = f
        } else { lastT = 0; realFps = -1 }

        val c = SmartEngine.caps(this)
        val cfg = r.cfg
        val mi = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        val sb = StringBuilder()
        sb.append("Perfil: ${r.profile.label} (${if (p.auto) "automático" else "manual"})\n")
        val d = SmartEngine.dims(this, cfg.res, SmartEngine.mime(cfg.codec))
        sb.append("Resolução: ${cfg.res}p (${d.w}x${d.h})\n")
        sb.append("FPS configurado: ${cfg.fps}" + (if (realFps >= 0) " · entregue: $realFps (varia com a tela)" else "") + "\n")
        sb.append("Bitrate: ${cfg.kbps / 1000.0} Mbps".replace(".0 Mbps", " Mbps") + (if (cfg.audio != "none") " + áudio ${cfg.audioKbps} kbps" else "") + "\n")
        sb.append("Espaço livre: ${fmtBytes(Storage.free())}\n")
        sb.append("Duração: ${fmtTime(RecState.elapsed())}" + (if (rec != null) " · arquivo ≈ ${fmtBytes(rec.bytes)}" else "") + "\n")
        sb.append("Encoder: ${if (cfg.codec == "hevc") "H.265" else "H.264"} · ${if (c.hw) "HARDWARE" else "software"} · ${c.encName}\n")
        sb.append("RAM livre: ${fmtBytes(mi.availMem)} de ${fmtBytes(mi.totalMem)}\n")
        val th = RecState.thermal
        sb.append("Temperatura: " + when { Build.VERSION.SDK_INT < 29 -> "indisponível"; th <= 0 -> "normal"; th == 1 -> "leve"; th == 2 -> "moderada"; th == 3 -> "alta ⚠"; else -> "crítica ⚠" })
        monTv?.text = sb.toString()
    }

    // ---------------------------------------------------------------- ações
    private fun audioLabel(a: String) = when (a) { "none" -> "Sem áudio"; "mic" -> "Microfone"; "both" -> "Interno + mic"; else -> "Interno" }

    private fun tile(label: String, value: String, click: () -> Unit): LinearLayout {
        val t = vbox().apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(pal.chip, dp(12).toFloat(), pal.stroke, dp(1))
            setOnClickListener { click() }
        }
        t.addView(tv(label, 11f, pal.dim))
        t.addView(tv(value, 15f, pal.text, true).apply { maxLines = 1 }, lpv(WRAP, WRAP, 0f, 0, dp(2), 0, 0))
        return t
    }

    private fun setAuto(a: Boolean) {
        if (a == p.auto) return
        if (!a) {
            // começa o modo manual a partir do que o perfil automático estava usando
            val prof = cur?.profile ?: Profile.LIGHT
            SmartEngine.applyProfile(this, p, prof)
        }
        p.auto = a
        render()
    }

    private fun pickProfile(pr: Profile) {
        if (p.auto) { toast("No modo automático o COSMY SMART ENGINE escolhe o perfil. Toque em MANUAL para escolher."); return }
        if (RecState.s != RecState.S.IDLE) { toast("Finalize a gravação para trocar de perfil."); return }
        val ok = SmartEngine.applyProfile(this, p, pr)
        if (!ok) toast("Este aparelho não alcança o perfil ${pr.label}; aplicada a configuração mínima segura.")
        else toast("Perfil ${pr.label} aplicado: ${p.res}p · ${p.fps} FPS · ${p.kbps / 1000} Mbps. Você pode personalizar.")
        render()
    }

    private fun manualGate(): Boolean {
        if (p.auto) { toast("Modo automático ativo. Toque em MANUAL para personalizar."); return false }
        if (RecState.s != RecState.S.IDLE) { toast("Finalize a gravação para alterar."); return false }
        return true
    }

    /** Lista com todas as opções; as não suportadas aparecem com ✕ e explicam o motivo ao tocar. */
    private fun <T> picker(title: String, opts: List<T>, label: (T) -> String, test: (T) -> String?, cur: T, apply: (T) -> Unit) {
        val reasons = opts.map { test(it) }
        val labels = opts.mapIndexed { i, o -> label(o) + if (reasons[i] != null) "   ✕" else "" }
        dlg(pal).setTitle(title).setSingleChoiceItems(labels.toTypedArray(), opts.indexOf(cur)) { d, i ->
            d.dismiss()
            val why = reasons[i]
            if (why != null) {
                dlg(pal).setTitle("Não suportado").setMessage("$why\n\nA configuração anterior foi mantida.").setPositiveButton("OK", null).show()
            } else { apply(opts[i]); render() }
        }.show()
    }

    private fun pickRes() {
        if (!manualGate()) return
        val base = SmartEngine.manualCfg(p)
        picker("Resolução", SmartEngine.RES, { if (it == 480) "480p" else if (it == 720) "720p HD" else if (it == 1080) "1080p Full HD" else if (it == 1440) "1440p 2K" else "2160p 4K" },
            { SmartEngine.check(this, base.copy(res = it)) }, p.res) { p.res = it }
    }

    private fun pickFps() {
        if (!manualGate()) return
        val base = SmartEngine.manualCfg(p)
        picker("FPS", SmartEngine.FPS, { "$it FPS" }, { SmartEngine.check(this, base.copy(fps = it)) }, p.fps) {
            p.fps = it
            SmartEngine.fpsNote(this, base.copy(fps = it))?.let { n -> toast(n) }
        }
    }

    private fun pickBitrate() {
        if (!manualGate()) return
        val base = SmartEngine.manualCfg(p)
        val opts = SmartEngine.BITRATES + listOf(-1)
        picker("Bitrate", opts, { if (it < 0) "Personalizado…" else "${it / 1000} Mbps" }, { if (it < 0) null else SmartEngine.check(this, base.copy(kbps = it)) },
            if (SmartEngine.BITRATES.contains(p.kbps)) p.kbps else -1) {
            if (it >= 0) p.kbps = it else customBitrate(base)
        }
    }

    private fun customBitrate(base: RecCfg) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "Mbps (ex.: 6)"; setTextColor(pal.text); setHintTextColor(pal.dim)
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        dlg(pal).setTitle("Bitrate personalizado").setView(box).setPositiveButton("OK") { _, _ ->
            val mb = et.text.toString().replace(',', '.').toDoubleOrNull()
            if (mb == null || mb <= 0) { toast("Valor inválido."); return@setPositiveButton }
            val k = (mb * 1000).roundToInt()
            val why = SmartEngine.check(this, base.copy(kbps = k))
            if (why != null) dlg(pal).setTitle("Não suportado").setMessage(why).setPositiveButton("OK", null).show()
            else { p.kbps = k; render() }
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun pickCodec() {
        if (!manualGate()) return
        val base = SmartEngine.manualCfg(p)
        picker("Formato de gravação", listOf("avc", "hevc"), { if (it == "hevc") "MP4 · H.265 (arquivos menores)" else "MP4 · H.264 (mais compatível)" },
            { SmartEngine.check(this, base.copy(codec = it)) }, p.codec) { p.codec = it }
    }

    private fun pickAudio() {
        if (RecState.s != RecState.S.IDLE) { toast("Finalize a gravação para alterar."); return }
        val keys = listOf("none", "internal", "mic", "both")
        val base = SmartEngine.manualCfg(p)
        picker("Áudio", keys, { when (it) { "none" -> "Sem áudio"; "internal" -> "Áudio interno"; "mic" -> "Microfone"; else -> "Interno + microfone" } },
            { SmartEngine.check(this, base.copy(audio = it)) }, p.audio) { p.audio = it }
    }

    private fun toggleBubble() {
        if (BubbleService.instance != null) {
            stopService(Intent(this, BubbleService::class.java))
            h.postDelayed({ render() }, 300)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Permita \"Sobrepor a outros apps\" para o COSMY REC e volte.")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        p.sp.edit().putBoolean("bubbleOn", true).apply()
        startForegroundService(Intent(this, BubbleService::class.java))
        h.postDelayed({ render() }, 400)
    }
}
