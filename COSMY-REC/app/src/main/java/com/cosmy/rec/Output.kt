package com.cosmy.rec

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Output {
    class Target(val uri: Uri?, val pfd: ParcelFileDescriptor?, val path: String?, val name: String)

    private const val DIR = "COSMY REC"
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun openVideo(ctx: Context): Target {
        val name = "COSMY_${stamp()}.mp4"
        return if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/$DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("Não foi possível criar o arquivo de vídeo.")
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Não foi possível abrir o arquivo de vídeo.")
            Target(uri, pfd, null, name)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), DIR)
            dir.mkdirs()
            Target(null, null, File(dir, name).absolutePath, name)
        }
    }

    /** Finaliza com segurança: ok=true publica o arquivo; ok=false remove arquivo vazio/corrompido. */
    fun finishVideo(ctx: Context, t: Target, ok: Boolean) {
        try { t.pfd?.close() } catch (e: Exception) { }
        if (t.uri != null) {
            if (ok) {
                val cv = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                ctx.contentResolver.update(t.uri, cv, null, null)
            } else ctx.contentResolver.delete(t.uri, null, null)
        } else if (t.path != null) {
            if (ok) MediaScannerConnection.scanFile(ctx, arrayOf(t.path), arrayOf("video/mp4"), null)
            else File(t.path).delete()
        }
    }

    fun saveShot(ctx: Context, bmp: Bitmap, fmt: String): Uri? {
        val png = fmt != "jpeg"
        val name = "COSMY_${stamp()}." + if (png) "png" else "jpg"
        val mime = if (png) "image/png" else "image/jpeg"
        val cf = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        return if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(cf, 95, it) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, done, null, null)
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), DIR)
            dir.mkdirs()
            val f = File(dir, name)
            FileOutputStream(f).use { bmp.compress(cf, 95, it) }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
            Uri.fromFile(f)
        }
    }
}
