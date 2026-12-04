package com.cosmy.rec

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class Item(
    val id: Long, val uri: Uri, val name: String, val dateSec: Long, val size: Long,
    val dur: Long, val w: Int, val h: Int, val video: Boolean
)

object Media {
    /** Lista os arquivos da pasta COSMY REC (vídeos ou capturas), mais novos primeiro. */
    fun query(ctx: Context, video: Boolean, limit: Int = 0): List<Item> {
        val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cols = if (video) arrayOf("_id", "_display_name", "date_added", "_size", "duration", "width", "height")
        else arrayOf("_id", "_display_name", "date_added", "_size", "width", "height")
        val out = ArrayList<Item>()
        try {
            ctx.contentResolver.query(base, cols, "bucket_display_name=?", arrayOf("COSMY REC"), "date_added DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val o = if (video) 1 else 0
                    out.add(
                        Item(
                            id, ContentUris.withAppendedId(base, id), c.getString(1) ?: "?", c.getLong(2), c.getLong(3),
                            if (video) c.getLong(4) else 0L, c.getInt(4 + o), c.getInt(5 + o), video
                        )
                    )
                    if (limit > 0 && out.size >= limit) break
                }
            }
        } catch (e: Exception) { }
        return out
    }
}
