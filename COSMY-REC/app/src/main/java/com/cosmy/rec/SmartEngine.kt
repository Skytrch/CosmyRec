package com.cosmy.rec

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RecCfg(
    val res: Int, val fps: Int, val kbps: Int, val audioKbps: Int,
    val codec: String, val audio: String, val volInt: Int, val volMic: Int
)

data class Size2(val w: Int, val h: Int)

enum class Profile(val label: String, val desc: String) {
    SUPER_LIGHT("SUPER LIGHT", "Aparelhos superfracos: mínimo de RAM, CPU e bateria, para não atrapalhar o jogo."),
    LIGHT("LIGHT", "Aparelhos de entrada: leve, estável e econômico, com boa imagem."),
    PERFORMANCE("PERFORMANCE", "Intermediários: alta qualidade, FPS elevado e áudio de qualidade."),
    ULTRA("ULTRA", "Aparelhos potentes: a máxima qualidade que o encoder entregar.")
}

class Caps(val ramMb: Long, val cores: Int, val hw: Boolean, val encName: String, val hevc: Boolean, val cls: Int, val score: Int)

object Storage {
    fun free(): Long = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (e: Exception) { 0L }
    fun total(): Long = try { StatFs(Environment.getExternalStorageDirectory().path).totalBytes } catch (e: Exception) { 1L }
}

/** Estado global leve da gravação, lido pela UI e pela bolha. */
object RecState {
    enum class S { IDLE, RECORDING, PAUSED }
    @Volatile var s = S.IDLE
    @Volatile var finishing = false
    @Volatile var startMs = 0L
    @Volatile var pausedMs = 0L
    @Volatile var pauseAt = 0L
    @Volatile var recorder: Recorder? = null
    @Volatile var thermal = 0
    @Volatile var kbpsTotal = 0
    val listeners = ConcurrentHashMap<String, () -> Unit>()

    fun elapsed(now: Long = android.os.SystemClock.elapsedRealtime()): Long = when (s) {
        S.IDLE -> 0L
        S.RECORDING -> now - startMs - pausedMs
        S.PAUSED -> pauseAt - startMs - pausedMs
    }
    fun changed() { listeners.values.forEach { it() } }
}

/**
 * COSMY SMART ENGINE: lê as capacidades REAIS do aparelho (RAM, encoder, resoluções/FPS/bitrate
 * que o codec declara suportar, taxa de atualização da tela) e escolhe/valida as configurações.
 */
object SmartEngine {
    val RES = listOf(480, 720, 1080, 1440, 2160)
    val FPS = listOf(24, 30, 45, 60, 90, 120)
    val BITRATES = listOf(2000, 4000, 8000, 12000, 20000, 40000, 60000, 80000)

    private class P(val res: Int, val fps: Int, val kbps: Int, val ak: Int)

    private val presets = mapOf(
        Profile.SUPER_LIGHT to listOf(P(720, 30, 4000, 96), P(480, 30, 2000, 64), P(480, 24, 2000, 64)),
        Profile.LIGHT to listOf(P(1080, 30, 8000, 128), P(720, 30, 4000, 128), P(480, 30, 2000, 96)),
        Profile.PERFORMANCE to listOf(P(1080, 60, 20000, 160), P(1080, 30, 12000, 128), P(720, 60, 8000, 128), P(720, 30, 4000, 128)),
        Profile.ULTRA to listOf(
            P(2160, 60, 80000, 192), P(2160, 30, 60000, 192), P(1440, 120, 60000, 192), P(1440, 90, 60000, 192),
            P(1440, 60, 40000, 192), P(1080, 120, 40000, 192), P(1080, 90, 40000, 160), P(1080, 60, 20000, 160)
        )
    )

    private val encCache = ConcurrentHashMap<String, MediaCodecInfo>()
    private var capsCache: Caps? = null

    fun mime(codec: String): String = if (codec == "hevc") MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC

    fun isHw(i: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) i.isHardwareAccelerated
        else !(i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android."))

    fun encoder(mime: String): MediaCodecInfo? {
        encCache[mime]?.let { return it }
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        val best = list.firstOrNull { isHw(it) } ?: list.firstOrNull()
        if (best != null) encCache[mime] = best
        return best
    }

    private fun vcaps(mime: String) = try { encoder(mime)?.getCapabilitiesForType(mime)?.videoCapabilities } catch (e: Exception) { null }

    @Suppress("DEPRECATION")
    fun nativeSize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val m = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(m)
            Pair(m.widthPixels, m.heightPixels)
        }
    }

    fun refreshHz(ctx: Context): Float = try {
        (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY).refreshRate
    } catch (e: Exception) { 60f }

    /** Tamanho de saída respeitando proporção da tela e o alinhamento exigido pelo encoder. */
    fun dims(ctx: Context, res: Int, mime: String): Size2 {
        val (nw, nh) = nativeSize(ctx)
        val short = min(nw, nh).toDouble()
        val long = max(nw, nh) * res / short
        val vc = vcaps(mime)
        val wa = max(2, vc?.widthAlignment ?: 2)
        val ha = max(2, vc?.heightAlignment ?: 2)
        fun al(v: Double, a: Int) = max(a, (v / a).roundToInt() * a)
        return if (nw > nh) Size2(al(long, wa), al(res.toDouble(), ha)) else Size2(al(res.toDouble(), wa), al(long, ha))
    }

    private fun hwOk(vc: MediaCodecInfo.VideoCapabilities, res: Int, fps: Int): Boolean {
        val h = res / 16 * 16
        val w = (res * 16 / 9) / 16 * 16
        return try { vc.areSizeAndRateSupported(w, h, fps.toDouble()) } catch (e: Exception) { false }
    }

    fun caps(ctx: Context): Caps {
        capsCache?.let { return it }
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val ramMb = mi.totalMem / 1048576
        val avc = MediaFormat.MIMETYPE_VIDEO_AVC
        val info = encoder(avc)
        val vc = vcaps(avc)
        val hw = info?.let { isHw(it) } ?: false
        var cls = 0
        if (vc != null) {
            if (hwOk(vc, 1080, 60)) cls = 1
            if (hwOk(vc, 1440, 60)) cls = 2
            if (hwOk(vc, 2160, 60)) cls = 3
        }
        val ramPts = when {
            ramMb < 4300 -> 0
            ramMb < 6300 -> 1
            ramMb < 8300 -> 2
            else -> 3
        }
        val score = if (hw) ramPts + cls else 0
        val hevc = encoder(MediaFormat.MIMETYPE_VIDEO_HEVC)?.let { isHw(it) } ?: false
        val c = Caps(ramMb, Runtime.getRuntime().availableProcessors(), hw, info?.name ?: "—", hevc, cls, score)
        capsCache = c
        return c
    }

    fun recommend(c: Caps): Profile = when {
        c.score <= 1 -> Profile.SUPER_LIGHT
        c.score == 2 -> Profile.LIGHT
        c.score <= 4 -> Profile.PERFORMANCE
        else -> Profile.ULTRA
    }

    /** null = suportado; senão, o MOTIVO pelo qual não é suportado. */
    fun check(ctx: Context, cfg: RecCfg): String? {
        val m = mime(cfg.codec)
        val name = if (cfg.codec == "hevc") "H.265 (HEVC)" else "H.264"
        val info = encoder(m) ?: return "Este aparelho não possui encoder $name."
        val vc = try { info.getCapabilitiesForType(m).videoCapabilities } catch (e: Exception) { return "Não foi possível ler as capacidades do encoder $name." }
        val ns = min(nativeSize(ctx).first, nativeSize(ctx).second)
        if (cfg.res > ns + 8) return "A tela deste aparelho tem ${ns}p; gravar em ${cfg.res}p seria só ampliar a imagem."
        val d = dims(ctx, cfg.res, m)
        if (!vc.isSizeSupported(d.w, d.h)) return "O encoder $name não suporta ${d.w}x${d.h}."
        if (!vc.areSizeAndRateSupported(d.w, d.h, cfg.fps.toDouble())) {
            val mx = try { vc.getSupportedFrameRatesFor(d.w, d.h).upper.toInt() } catch (e: Exception) { 0 }
            return "O encoder não entrega ${cfg.fps} FPS em ${cfg.res}p" + if (mx > 0) " (máximo ≈ $mx FPS)." else "."
        }
        val br = vc.bitrateRange
        if (!br.contains(cfg.kbps * 1000)) return "Bitrate fora da faixa do encoder (${br.lower / 1000}–${br.upper / 1000} kbps)."
        if ((cfg.audio == "internal" || cfg.audio == "both") && Build.VERSION.SDK_INT < 29)
            return "Áudio interno exige Android 10 ou superior."
        return null
    }

    fun fpsNote(ctx: Context, cfg: RecCfg): String? {
        val hz = refreshHz(ctx).roundToInt()
        return if (cfg.fps > hz + 1)
            "A tela opera a $hz Hz: o Android só entrega cerca de $hz quadros/s (jogos e apps também podem limitar o FPS)."
        else null
    }

    private fun mk(p: Prefs, res: Int, fps: Int, kbps: Int, ak: Int, codec: String) =
        RecCfg(res, fps, kbps, if (p.audioKbps > 0) p.audioKbps else ak, codec, p.audio, p.volInt, p.volMic)

    fun manualCfg(p: Prefs) = mk(p, p.res, p.fps, p.kbps, 128, p.codec)

    /** Primeira configuração do perfil que o hardware realmente suporta. */
    fun fit(ctx: Context, prof: Profile, p: Prefs): Pair<RecCfg, Boolean> {
        val hz = refreshHz(ctx).roundToInt()
        for (pr in presets[prof]!!) {
            if (pr.fps > hz + 1) continue
            val cfg = mk(p, pr.res, pr.fps, pr.kbps, pr.ak, "avc")
            if (check(ctx, cfg) == null) return Pair(cfg, true)
        }
        return Pair(mk(p, 480, 24, 2000, 64, "avc"), false)
    }

    /** Usado ao escolher um perfil no modo manual: grava res/fps/bitrate do perfil como ponto de partida. */
    fun applyProfile(ctx: Context, p: Prefs, prof: Profile): Boolean {
        val (cfg, ok) = fit(ctx, prof, p)
        p.profile = prof.name
        p.res = cfg.res; p.fps = cfg.fps; p.kbps = cfg.kbps
        return ok
    }

    class Resolved(val cfg: RecCfg, val profile: Profile, val notes: List<String>, val error: String?)

    fun resolve(ctx: Context, p: Prefs): Resolved {
        val c = caps(ctx)
        val notes = ArrayList<String>()
        if (p.auto) {
            val prof = recommend(c)
            val (cfg, ok) = fit(ctx, prof, p)
            val first = presets[prof]!!.first()
            if (!ok) notes.add("Limitações detectadas: usando a configuração mínima segura.")
            else if (cfg.res != first.res || cfg.fps != first.fps) notes.add("Ajustado à capacidade real do aparelho: ${cfg.res}p a ${cfg.fps} FPS.")
            if (!c.hw) notes.add("Sem encoder por hardware: a gravação será feita por software e pesa mais.")
            fpsNote(ctx, cfg)?.let { notes.add(it) }
            return Resolved(cfg, prof, notes, null)
        }
        val cfg = manualCfg(p)
        val prof = try { Profile.valueOf(p.profile) } catch (e: Exception) { Profile.LIGHT }
        fpsNote(ctx, cfg)?.let { notes.add(it) }
        return Resolved(cfg, prof, notes, check(ctx, cfg))
    }
}
