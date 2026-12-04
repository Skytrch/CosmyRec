package com.cosmy.rec

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** Biblioteca própria: vídeos e capturas, agrupados por data. */
class LibraryActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var p: Prefs
    private var videos = true
    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private val cache = LruCache<String, Bitmap>(30)
    private val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
    private var list: ListView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        videos = intent.getStringExtra("tab") != "shots"
    }

    override fun onResume() { super.onResume(); render() }
    override fun onDestroy() { pool.shutdownNow(); super.onDestroy() }

    private fun render() {
        pal = palOf(this); p = Prefs(this)
        val rootCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        val top = hbox().apply { setPadding(dp(14), dp(10), dp(14), dp(6)) }
        top.addView(tv("‹", 30f, pal.accent2, true).apply { setPadding(dp(6), 0, dp(14), 0); setOnClickListener { finish() } })
        top.addView(tv("Biblioteca", 22f, pal.text, true))
        rootCol.addView(top)
        val tabs = hbox().apply { setPadding(dp(14), dp(4), dp(14), dp(8)) }
        tabs.addView(pill(pal, "VÍDEOS", videos) { videos = true; render() }, lpv(0, WRAP, 1f, 0, 0, dp(6), 0))
        tabs.addView(pill(pal, "CAPTURAS", !videos) { videos = false; render() }, lpv(0, WRAP, 1f, dp(6), 0, 0, 0))
        rootCol.addView(tabs)

        val items = Media.query(this, videos)
        val rows = ArrayList<Any>()
        var last = ""
        for (it in items) {
            val d = df.format(Date(it.dateSec * 1000))
            if (d != last) { rows.add(d); last = d }
            rows.add(it)
        }
        val frame = FrameLayout(this)
        val lv = ListView(this).apply {
            divider = null; setBackgroundColor(pal.bg); clipToPadding = false
            setPadding(dp(12), 0, dp(12), dp(24)); adapter = Adapter(rows); selector = android.graphics.drawable.ColorDrawable(0)
        }
        list = lv
        frame.addView(lv, FrameLayout.LayoutParams(MATCH, MATCH))
        if (items.isEmpty()) frame.addView(
            tv(if (videos) "Nenhuma gravação ainda.\nToque em GRAVAR na tela inicial." else "Nenhuma captura ainda.\nUse o botão 📷 da bolha.", 15f, pal.dim).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH, MATCH)
        )
        rootCol.addView(frame, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(rootCol)
        chrome(pal, rootCol)
    }

    private inner class Adapter(val rows: List<Any>) : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i] is String) 0 else 1
        override fun isEnabled(i: Int) = rows[i] !is String

        override fun getView(i: Int, cv: View?, parent: ViewGroup): View {
            val r = rows[i]
            if (r is String) {
                val t = (cv as? TextView) ?: tv("", 12f, pal.dim, true).apply { setPadding(dp(4), dp(14), 0, dp(6)) }
                t.text = r.uppercase()
                return t
            }
            val item = r as Item
            val row = (cv as? LinearLayout) ?: buildRow()
            val iv = row.getChildAt(0) as ImageView
            val info = row.getChildAt(1) as LinearLayout
            (info.getChildAt(0) as TextView).text = item.name
            val meta = p.getMeta(item.name)
            val sb = StringBuilder(fmtBytes(item.size))
            if (item.h > 0) sb.append(" · ${minOf(item.w, item.h)}p")
            if (item.video) {
                sb.append(" · ${fmtTime(item.dur)}")
                if (meta != null && meta.first > 0) sb.append(" · ${meta.first} FPS")
            }
            (info.getChildAt(1) as TextView).text = sb.toString()
            row.setOnClickListener { open(item) }
            (row.getChildAt(2) as TextView).setOnClickListener { v -> menu(v, item) }
            thumb(item, iv)
            return row
        }

        private fun buildRow(): LinearLayout {
            val row = hbox().apply {
                setPadding(dp(10), dp(8), dp(4), dp(8))
                background = shape(pal.card, dp(14).toFloat(), pal.stroke, dp(1))
                layoutParams = AbsListViewLp()
            }
            val iv = ImageView(this@LibraryActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; roundClip(dp(10).toFloat()); setBackgroundColor(pal.chip) }
            row.addView(iv, lpv(dp(64), dp(64)))
            val info = vbox()
            info.addView(tv("", 14f, pal.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
            info.addView(tv("", 12f, pal.dim))
            row.addView(info, lpv(0, WRAP, 1f, dp(12), 0, dp(4), 0))
            row.addView(tv("⋮", 24f, pal.accent2, true).apply { setPadding(dp(14), dp(10), dp(14), dp(10)) })
            return row
        }

        private fun AbsListViewLp() = android.widget.AbsListView.LayoutParams(MATCH, WRAP)
    }

    @Suppress("DEPRECATION")
    private fun thumb(it: Item, iv: ImageView) {
        val key = it.uri.toString()
        iv.tag = key
        val c = cache.get(key)
        if (c != null) { iv.setImageBitmap(c); return }
        iv.setImageDrawable(null)
        pool.execute {
            val bm: Bitmap? = try {
                if (Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(it.uri, Size(200, 200), null)
                else if (it.video) MediaStore.Video.Thumbnails.getThumbnail(contentResolver, it.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                else MediaStore.Images.Thumbnails.getThumbnail(contentResolver, it.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
            } catch (e: Exception) { null }
            if (bm != null) { cache.put(key, bm); ui.post { if (iv.tag == key) iv.setImageBitmap(bm) } }
        }
    }

    private fun open(it: Item) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, if (it.video) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) { Toast.makeText(this, "Nenhum app para abrir o arquivo.", Toast.LENGTH_SHORT).show() }
    }

    private fun menu(anchor: View, it: Item) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, if (it.video) "Reproduzir" else "Abrir")
        m.menu.add(0, 2, 1, "Compartilhar")
        m.menu.add(0, 3, 2, "Renomear")
        m.menu.add(0, 4, 3, "Informações")
        m.menu.add(0, 5, 4, "Excluir")
        m.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                1 -> open(it)
                2 -> share(it)
                3 -> rename(it)
                4 -> info(it)
                5 -> delete(it)
            }
            true
        }
        m.show()
    }

    private fun share(it: Item) {
        val i = Intent(Intent.ACTION_SEND).setType(if (it.video) "video/mp4" else "image/*")
            .putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, "Compartilhar"))
    }

    private fun rename(it: Item) {
        val dot = it.name.lastIndexOf('.')
        val ext = if (dot >= 0) it.name.substring(dot) else ""
        val et = EditText(this).apply { setText(if (dot >= 0) it.name.substring(0, dot) else it.name); setTextColor(pal.text); setSingleLine() }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        dlg(pal).setTitle("Renomear").setView(box)
            .setPositiveButton("OK") { _, _ ->
                val n = et.text.toString().trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (n.isNotEmpty()) {
                    try {
                        val cv = ContentValues().apply { put("_display_name", n + ext) }
                        contentResolver.update(it.uri, cv, null, null)
                    } catch (e: Exception) { Toast.makeText(this, "Não foi possível renomear.", Toast.LENGTH_SHORT).show() }
                    render()
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun delete(it: Item) {
        dlg(pal).setTitle("Excluir?").setMessage(it.name)
            .setPositiveButton("Excluir") { _, _ ->
                try { contentResolver.delete(it.uri, null, null) } catch (e: Exception) { Toast.makeText(this, "Não foi possível excluir.", Toast.LENGTH_SHORT).show() }
                render()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun info(it: Item) {
        val sb = StringBuilder()
        sb.append("Nome: ${it.name}\n")
        sb.append("Data: ${DateFormat.getDateTimeInstance().format(Date(it.dateSec * 1000))}\n")
        sb.append("Tamanho: ${fmtBytes(it.size)}\n")
        if (it.h > 0) sb.append("Resolução: ${it.w}x${it.h}\n")
        if (it.video) {
            sb.append("Duração: ${fmtTime(it.dur)}\n")
            val meta = p.getMeta(it.name)
            var br = 0
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, it.uri)
                br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                r.release()
            } catch (e: Exception) { }
            sb.append("FPS: ${if (meta != null && meta.first > 0) meta.first.toString() else "—"}\n")
            val kb = if (br > 0) br / 1000 else meta?.second ?: 0
            sb.append("Bitrate: ${if (kb > 0) "${kb} kbps" else "—"}\n")
        }
        dlg(pal).setTitle("Informações").setMessage(sb.toString()).setPositiveButton("OK", null).show()
    }
}
