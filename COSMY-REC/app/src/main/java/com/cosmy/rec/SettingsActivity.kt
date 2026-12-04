package com.cosmy.rec

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast

class SettingsActivity : Activity() {
    private lateinit var p: Prefs
    private lateinit var pal: Pal

    override fun onResume() { super.onResume(); render() }

    private fun render() {
        p = Prefs(this); pal = palOf(this)
        val sv = ScrollView(this).apply { setBackgroundColor(pal.bg) }
        val col = vbox().apply { setPadding(dp(16), dp(10), dp(16), dp(28)) }
        sv.addView(col)
        val top = hbox().apply { setPadding(0, dp(4), 0, dp(8)) }
        top.addView(tv("‹", 30f, pal.accent2, true).apply { setPadding(dp(4), 0, dp(14), 0); setOnClickListener { finish() } })
        top.addView(tv("Configurações", 22f, pal.text, true))
        col.addView(top)

        section(col, "APARÊNCIA")
        row(col, "Tema", mapOf("auto" to "Automático (Android)", "dark" to "Escuro", "light" to "Claro")[p.theme] ?: "") {
            choose("Tema", listOf("Automático (Android)", "Escuro", "Claro"), listOf("auto", "dark", "light").indexOf(p.theme)) { p.theme = listOf("auto", "dark", "light")[it]; render() }
        }

        section(col, "ÁUDIO")
        val audioKeys = listOf("none", "internal", "mic", "both")
        val audioLabels = listOf("Sem áudio", "Áudio interno", "Microfone", "Interno + microfone")
        row(col, "Fonte de áudio", audioLabels[audioKeys.indexOf(p.audio).coerceAtLeast(0)]) {
            choose("Fonte de áudio", audioLabels, audioKeys.indexOf(p.audio)) { i ->
                val k = audioKeys[i]
                if ((k == "internal" || k == "both") && Build.VERSION.SDK_INT < 29)
                    Toast.makeText(this, "Áudio interno exige Android 10 ou superior.", Toast.LENGTH_LONG).show()
                else { p.audio = k; render() }
            }
        }
        row(col, "Volume do áudio interno", "${p.volInt}%") { seek("Volume do áudio interno", 0, 200, p.volInt, "%") { p.volInt = it; render() } }
        row(col, "Volume do microfone", "${p.volMic}%") { seek("Volume do microfone", 0, 200, p.volMic, "%") { p.volMic = it; render() } }
        val akl = listOf(0, 64, 96, 128, 192)
        row(col, "Qualidade do áudio", if (p.audioKbps == 0) "Automática" else "${p.audioKbps} kbps") {
            choose("Qualidade do áudio", akl.map { if (it == 0) "Automática (pelo perfil)" else "$it kbps" }, akl.indexOf(p.audioKbps)) { p.audioKbps = akl[it]; render() }
        }
        note(col, "O Android pode bloquear a captura de áudio interno em alguns apps/jogos (nesse caso a trilha fica em silêncio).")

        section(col, "BOLHA FLUTUANTE")
        row(col, "Transparência", "${p.bubbleAlpha}%") { seek("Opacidade da bolha", 30, 100, p.bubbleAlpha, "%") { p.bubbleAlpha = it; refreshBubble(); render() } }
        row(col, "Modo compacto", if (p.bubbleCompact) "Ligado" else "Desligado") { p.bubbleCompact = !p.bubbleCompact; refreshBubble(); render() }

        section(col, "CAPTURAS DE TELA")
        row(col, "Formato", if (p.shotFmt == "png") "PNG" else "JPEG") {
            choose("Formato da captura", listOf("PNG (sem perdas)", "JPEG (menor)"), if (p.shotFmt == "png") 0 else 1) { p.shotFmt = if (it == 0) "png" else "jpeg"; render() }
        }
        note(col, "As capturas são salvas automaticamente em Imagens/COSMY REC, organizadas por data na Biblioteca.")

        section(col, "PRIVACIDADE")
        note(col, "• O COSMY REC só grava depois da sua autorização do sistema e mostra uma notificação enquanto grava.\n• Vídeos e capturas ficam apenas no seu aparelho. O app não tem permissão de internet.\n• Conteúdo protegido pelo Android/apps (ex.: DRM, bancos) não é capturado.")

        section(col, "SOBRE")
        val c = SmartEngine.caps(this)
        note(col, "COSMY REC 1.0.0\nRAM: ${c.ramMb} MB · Núcleos: ${c.cores}\nEncoder H.264: ${c.encName} (${if (c.hw) "hardware" else "software"})\nH.265 por hardware: ${if (c.hevc) "sim" else "não"}\nClasse de desempenho: ${c.score}/6")

        setContentView(sv)
        chrome(pal, sv)
    }

    private fun refreshBubble() {
        if (BubbleService.instance != null) startService(Intent(this, BubbleService::class.java).setAction(BubbleService.A_REFRESH))
    }

    private fun section(col: LinearLayout, t: String) {
        col.addView(tv(t, 11f, pal.accent2, true).apply { letterSpacing = 0.12f }, lpv(WRAP, WRAP, 0f, dp(4), dp(18), 0, dp(6)))
    }

    private fun note(col: LinearLayout, t: String) {
        col.addView(tv(t, 12f, pal.dim).apply { setLineSpacing(0f, 1.15f) }, lpv(MATCH, WRAP, 0f, dp(4), dp(4), dp(4), dp(2)))
    }

    private fun row(col: LinearLayout, title: String, value: String, click: () -> Unit) {
        val r = hbox().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = shape(pal.card, dp(14).toFloat(), pal.stroke, dp(1))
            setOnClickListener { click() }
        }
        r.addView(tv(title, 15f, pal.text), lpv(0, WRAP, 1f))
        r.addView(tv(value, 14f, pal.accent2, true))
        col.addView(r, lpv(MATCH, WRAP, 0f, 0, dp(3), 0, dp(3)))
    }

    private fun choose(title: String, labels: List<String>, cur: Int, onPick: (Int) -> Unit) {
        dlg(pal).setTitle(title).setSingleChoiceItems(labels.toTypedArray(), cur) { d, i -> d.dismiss(); onPick(i) }.show()
    }

    private fun seek(title: String, lo: Int, hi: Int, cur: Int, unit: String, onSet: (Int) -> Unit) {
        val sb = SeekBar(this).apply { max = hi - lo; progress = cur - lo }
        val lbl = tv("$cur$unit", 16f, pal.text, true)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, u: Boolean) { lbl.text = "${v + lo}$unit" }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        val box = vbox().apply { setPadding(dp(24), dp(12), dp(24), 0); addView(lbl); addView(sb) }
        dlg(pal).setTitle(title).setView(box).setPositiveButton("OK") { _, _ -> onSet(sb.progress + lo) }.setNegativeButton("Cancelar", null).show()
    }
}
