package com.cosmy.rec

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/** Activity transparente: valida a configuração, pede permissões e o consentimento de captura. */
class ProjectionActivity : Activity() {
    private var mode = "rec"

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        mode = intent.getStringExtra("mode") ?: "rec"
        val p = Prefs(this)
        if (mode == "rec") {
            if (RecState.s != RecState.S.IDLE || RecState.finishing) { toast("Já existe uma gravação em andamento."); finish(); return }
            val res = SmartEngine.resolve(this, p)
            if (res.error != null) {
                dlg(palOf(this)).setTitle("Configuração não suportada")
                    .setMessage(res.error + "\n\nNada foi alterado: no modo manual o COSMY REC não reduz a qualidade sem a sua autorização.")
                    .setPositiveButton("OK") { _, _ -> finish() }
                    .setOnCancelListener { finish() }.show()
                return
            }
        }
        val need = ArrayList<String>()
        if (mode == "rec" && (p.audio == "mic" || p.audio == "both") && !granted(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT < 29 && !granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)) need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 7) else ask()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
    private fun cancelled() { BubbleService.instance?.setHidden(false); finish() }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        val p = Prefs(this)
        val micNeeded = mode == "rec" && (p.audio == "mic" || p.audio == "both")
        if (micNeeded && !granted(Manifest.permission.RECORD_AUDIO)) {
            toast("Sem permissão do microfone. Escolha outra fonte de áudio em Configurações.")
            cancelled(); return
        }
        if (Build.VERSION.SDK_INT < 29 && !granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            toast("Sem permissão de armazenamento para salvar o arquivo."); cancelled(); return
        }
        ask()
    }

    private fun ask() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val it = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(it, 42)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(rc: Int, result: Int, data: Intent?) {
        super.onActivityResult(rc, result, data)
        if (rc == 42 && result == RESULT_OK && data != null) {
            val i = Intent(this, RecorderService::class.java)
                .setAction(if (mode == "shot") RecorderService.A_SHOT else RecorderService.A_START)
                .putExtra(RecorderService.X_CODE, result)
                .putExtra(RecorderService.X_DATA, data)
            startForegroundService(i)
            finish()
        } else {
            toast("Captura de tela não autorizada.")
            cancelled()
        }
    }
}
