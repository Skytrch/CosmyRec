package com.cosmy.rec

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max

/** Muxer MP4 compartilhado entre as threads de vídeo e áudio; só inicia quando todas as trilhas existem. */
class Mux(private val mm: MediaMuxer, private val expected: Int) {
    private var added = 0
    @Volatile private var started = false
    private val latch = CountDownLatch(1)
    val bytes = AtomicLong()

    fun addTrack(f: MediaFormat): Int {
        val idx = synchronized(this) {
            val i = mm.addTrack(f)
            added++
            if (added == expected) { mm.start(); started = true; latch.countDown() }
            i
        }
        if (!latch.await(8, TimeUnit.SECONDS)) throw IllegalStateException("Timeout ao iniciar o arquivo de vídeo")
        return idx
    }

    @Synchronized fun write(t: Int, b: ByteBuffer, i: MediaCodec.BufferInfo) {
        if (started) { mm.writeSampleData(t, b, i); bytes.addAndGet(i.size.toLong()) }
    }

    @Synchronized fun stop() {
        try { if (started) mm.stop() } catch (e: Exception) { }
        try { mm.release() } catch (e: Exception) { }
    }
}

/**
 * Pipeline próprio: tela -> VirtualDisplay -> MediaCodec (encoder por hardware via Surface) -> MediaMuxer.
 * Áudio: AudioPlaybackCapture (interno) e/ou microfone -> mix com volumes independentes -> AAC -> MediaMuxer.
 */
class Recorder(
    private val ctx: Context,
    private val proj: MediaProjection,
    private val cfg: RecCfg,
    private val w: Int,
    private val h: Int,
    private val dpi: Int,
    private val target: Output.Target
) {
    companion object { const val SR = 44100 }

    @Volatile var paused = false
    @Volatile private var running = false
    val frames = AtomicLong()
    @Volatile private var finalBytes = 0L
    val bytes: Long get() = mux?.bytes?.get() ?: finalBytes

    private var vEnc: MediaCodec? = null
    private var aEnc: MediaCodec? = null
    private var vd: VirtualDisplay? = null
    private var surface: Surface? = null
    private var mux: Mux? = null
    private var recInt: AudioRecord? = null
    private var recMic: AudioRecord? = null
    private var vThread: Thread? = null
    private var aThread: Thread? = null
    private var startUs = 0L
    @Volatile private var pausedAccum = 0L
    private var pauseStart = 0L
    private var vOffset = Long.MIN_VALUE
    private var aTrack = -1
    private var lastA = -1L

    fun start() {
        val mime = SmartEngine.mime(cfg.codec)
        val info = SmartEngine.encoder(mime) ?: throw IllegalStateException("Encoder de vídeo indisponível")
        val wantInt = cfg.audio == "internal" || cfg.audio == "both"
        val wantMic = cfg.audio == "mic" || cfg.audio == "both"
        val hasAudio = wantInt || wantMic
        try {
            if (wantInt) recInt = buildInternal()
            if (wantMic) recMic = buildMic()

            val vf = MediaFormat.createVideoFormat(mime, w, h)
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            vf.setInteger(MediaFormat.KEY_BIT_RATE, cfg.kbps * 1000)
            vf.setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
            vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)
            vf.setInteger(MediaFormat.KEY_PRIORITY, 0)
            val venc = MediaCodec.createByCodecName(info.name)
            venc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = venc.createInputSurface()
            venc.start()
            vEnc = venc

            if (hasAudio) {
                val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SR, 2)
                af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                af.setInteger(MediaFormat.KEY_BIT_RATE, cfg.audioKbps * 1000)
                af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                val aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                aenc.start()
                aEnc = aenc
            }

            val mm = if (target.pfd != null) MediaMuxer(target.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            else MediaMuxer(target.path!!, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            mux = Mux(mm, if (hasAudio) 2 else 1)

            startUs = System.nanoTime() / 1000
            running = true
            vThread = Thread({ safely { videoLoop() } }, "cosmy-video").also { it.start() }
            if (hasAudio) aThread = Thread({ safely { audioLoop() } }, "cosmy-audio").also { it.start() }
            vd = proj.createVirtualDisplay(
                "COSMY", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null
            )
        } catch (e: Exception) {
            running = false
            release()
            throw e
        }
    }

    private inline fun safely(f: () -> Unit) { try { f() } catch (t: Throwable) { } }

    @SuppressLint("NewApi", "MissingPermission")
    private fun buildInternal(): AudioRecord {
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Áudio interno exige Android 10 ou superior")
        val apc = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(max(min, 16384))
            .setAudioPlaybackCaptureConfig(apc).build()
        if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); throw IllegalStateException("Não foi possível iniciar a captura de áudio interno") }
        return ar
    }

    @SuppressLint("MissingPermission")
    private fun buildMic(): AudioRecord {
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, 8192))
        if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); throw IllegalStateException("Não foi possível iniciar o microfone (outro app pode estar usando)") }
        return ar
    }

    fun pause() {
        if (paused) return
        pauseStart = System.nanoTime() / 1000
        paused = true
    }

    fun resume() {
        if (!paused) return
        pausedAccum += System.nanoTime() / 1000 - pauseStart
        paused = false
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            vEnc?.setParameters(b)
        } catch (e: Exception) { }
    }

    private fun videoLoop() {
        val enc = vEnc ?: return
        val info = MediaCodec.BufferInfo()
        var track = -1
        var lastV = -1L
        while (true) {
            val idx = try { enc.dequeueOutputBuffer(info, 10_000) } catch (e: Exception) { break }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = try { mux!!.addTrack(enc.outputFormat) } catch (e: Exception) { break }
            } else if (idx >= 0) {
                val buf = enc.getOutputBuffer(idx)
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val cfgFlag = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (!cfgFlag && info.size > 0 && buf != null && track >= 0 && !paused) {
                    if (vOffset == Long.MIN_VALUE) {
                        val nowUs = System.nanoTime() / 1000
                        val raw = info.presentationTimeUs
                        vOffset = if (abs(raw - nowUs) > 3_000_000) raw - nowUs else 0L
                    }
                    var pts = info.presentationTimeUs - vOffset - startUs - pausedAccum
                    if (pts < 0) pts = 0
                    if (pts <= lastV) pts = lastV + 1
                    lastV = pts
                    info.presentationTimeUs = pts
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    mux!!.write(track, buf, info)
                    frames.incrementAndGet()
                }
                enc.releaseOutputBuffer(idx, false)
                if (eos) break
            }
        }
    }

    private fun clip(v: Int): Short = if (v > 32767) 32767 else if (v < -32768) -32768 else v.toShort()

    private fun audioLoop() {
        val ae = aEnc ?: return
        val fr = 1024
        val pb = ShortArray(fr * 2)
        val mic = ShortArray(fr)
        val mix = ShortArray(fr * 2)
        val info = MediaCodec.BufferInfo()
        val gI = cfg.volInt / 100f
        val gM = cfg.volMic / 100f
        val chunkUs = fr * 1_000_000L / SR
        try { recInt?.startRecording(); recMic?.startRecording() } catch (e: Exception) { }
        var base = -1L
        var count = 0L
        while (running) {
            val nI = max(0, recInt?.read(pb, 0, pb.size, AudioRecord.READ_BLOCKING) ?: 0)
            val nM = max(0, recMic?.read(mic, 0, mic.size, AudioRecord.READ_BLOCKING) ?: 0)
            val nowUs = System.nanoTime() / 1000
            if (paused) { base = -1; drainAudio(ae, info, false); continue }
            if (base < 0) { base = max(0L, nowUs - chunkUs - startUs - pausedAccum); count = 0 }
            for (i in 0 until fr) {
                var l = 0
                var r = 0
                if (2 * i + 1 < nI) { l += (pb[2 * i] * gI).toInt(); r += (pb[2 * i + 1] * gI).toInt() }
                if (i < nM) { val m = (mic[i] * gM).toInt(); l += m; r += m }
                mix[2 * i] = clip(l)
                mix[2 * i + 1] = clip(r)
            }
            val pts = base + count * 1_000_000L / SR
            count += fr
            val ii = ae.dequeueInputBuffer(10_000)
            if (ii >= 0) {
                val ib = ae.getInputBuffer(ii)!!
                ib.clear()
                ib.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(mix)
                ae.queueInputBuffer(ii, 0, mix.size * 2, pts, 0)
            }
            drainAudio(ae, info, false)
        }
        // fim de fluxo
        try { recInt?.stop(); recMic?.stop() } catch (e: Exception) { }
        val ii = ae.dequeueInputBuffer(100_000)
        if (ii >= 0) ae.queueInputBuffer(ii, 0, 0, base.coerceAtLeast(0) + count * 1_000_000L / SR, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drainAudio(ae, info, true)
    }

    private fun drainAudio(ae: MediaCodec, info: MediaCodec.BufferInfo, untilEos: Boolean) {
        var tries = 0
        while (true) {
            val idx = ae.dequeueOutputBuffer(info, if (untilEos) 20_000 else 0)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEos || ++tries > 50) return else continue
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { aTrack = mux!!.addTrack(ae.outputFormat); continue }
            if (idx < 0) continue
            val buf = ae.getOutputBuffer(idx)
            val cfgFlag = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (!cfgFlag && info.size > 0 && buf != null && aTrack >= 0) {
                var pts = info.presentationTimeUs
                if (pts <= lastA) pts = lastA + 1
                lastA = pts
                info.presentationTimeUs = pts
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                mux!!.write(aTrack, buf, info)
            }
            ae.releaseOutputBuffer(idx, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Captura um quadro durante a gravação trocando o destino do VirtualDisplay por instantes. */
    fun grabFrame(): Bitmap? {
        val d = vd ?: return null
        val s = surface ?: return null
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val ht = HandlerThread("cosmy-shot").also { it.start() }
        val latch = CountDownLatch(1)
        var bmp: Bitmap? = null
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) {
                if (bmp == null) bmp = Shot.toBitmap(img, w, h)
                img.close()
                latch.countDown()
            }
        }, Handler(ht.looper))
        try {
            d.surface = reader.surface
            latch.await(1500, TimeUnit.MILLISECONDS)
        } finally {
            try { d.surface = s } catch (e: Exception) { }
            reader.close()
            ht.quitSafely()
        }
        return bmp
    }

    fun stop() {
        if (!running && vEnc == null) return
        running = false
        try { vd?.release() } catch (e: Exception) { }
        vd = null
        try { vEnc?.signalEndOfInputStream() } catch (e: Exception) { }
        try { vThread?.join(4000) } catch (e: Exception) { }
        try { aThread?.join(4000) } catch (e: Exception) { }
        release()
    }

    private fun release() {
        try { vd?.release() } catch (e: Exception) { }
        try { surface?.release() } catch (e: Exception) { }
        try { vEnc?.stop() } catch (e: Exception) { }
        try { vEnc?.release() } catch (e: Exception) { }
        try { aEnc?.stop() } catch (e: Exception) { }
        try { aEnc?.release() } catch (e: Exception) { }
        try { recInt?.release() } catch (e: Exception) { }
        try { recMic?.release() } catch (e: Exception) { }
        vEnc = null; aEnc = null; recInt = null; recMic = null; surface = null
        finalBytes = mux?.bytes?.get() ?: finalBytes
        mux?.stop()
        mux = null
    }
}

/** Captura de tela única (sem gravação em andamento). */
object Shot {
    fun toBitmap(img: Image, w: Int, h: Int): Bitmap {
        val pl = img.planes[0]
        val bw = pl.rowStride / pl.pixelStride
        val bmp = Bitmap.createBitmap(bw, img.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(pl.buffer)
        return if (bw != w || img.height != h) Bitmap.createBitmap(bmp, 0, 0, minOf(w, bw), minOf(h, img.height)) else bmp
    }

    fun capture(proj: MediaProjection, w: Int, h: Int, dpi: Int): Bitmap? {
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val ht = HandlerThread("cosmy-shot1").also { it.start() }
        val latch = CountDownLatch(1)
        var bmp: Bitmap? = null
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) {
                if (bmp == null) bmp = toBitmap(img, w, h)
                img.close()
                latch.countDown()
            }
        }, Handler(ht.looper))
        var vd: VirtualDisplay? = null
        try {
            vd = proj.createVirtualDisplay("COSMY-SHOT", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null)
            latch.await(2000, TimeUnit.MILLISECONDS)
        } finally {
            try { vd?.release() } catch (e: Exception) { }
            reader.close()
            ht.quitSafely()
        }
        return bmp
    }
}
