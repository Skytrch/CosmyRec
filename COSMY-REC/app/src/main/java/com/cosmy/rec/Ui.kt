package com.cosmy.rec

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Paleta COSMY: tema escuro (preto + violeta neon) e claro (branco + violeta). */
class Pal(val dark: Boolean) {
    val bg = (if (dark) 0xFF07040F else 0xFFF6F3FC).toInt()
    val card = (if (dark) 0xFF140C26 else 0xFFFFFFFF).toInt()
    val stroke = (if (dark) 0xFF2E1B52 else 0xFFE2D9F5).toInt()
    val text = (if (dark) 0xFFF1EBFF else 0xFF1B1030).toInt()
    val dim = (if (dark) 0xFF9C8BC4 else 0xFF6B5C8F).toInt()
    val accent = (if (dark) 0xFF8B5CF6 else 0xFF7C3AED).toInt()
    val accent2 = (if (dark) 0xFFC084FC else 0xFFA855F7).toInt()
    val chip = (if (dark) 0xFF1D1138 else 0xFFF0EAFB).toInt()
    val danger = 0xFFEF4444.toInt()
    val warn = 0xFFF59E0B.toInt()
}

fun palOf(c: Context): Pal {
    val dark = when (Prefs(c).theme) {
        "dark" -> true
        "light" -> false
        else -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    return Pal(dark)
}

object Img {
    private val m = HashMap<Int, Bitmap>()
    fun get(c: Context, id: Int, sample: Int): Bitmap = m.getOrPut(id * 100 + sample) {
        val o = BitmapFactory.Options()
        o.inSampleSize = sample
        BitmapFactory.decodeResource(c.resources, id, o)
    }
    fun clear() = m.clear()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun shape(color: Int, r: Float, stroke: Int = 0, sw: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = r
        if (sw > 0) setStroke(sw, stroke)
    }

fun gradShape(c1: Int, c2: Int, r: Float): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply { cornerRadius = r }

fun View.roundClip(r: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
    }
    clipToOutline = true
}

fun View.ovalClip() {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
    }
    clipToOutline = true
}

fun Context.tv(t: String, sp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = t; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.vbox(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.hbox(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

fun lpv(w: Int, h: Int, wt: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    LinearLayout.LayoutParams(w, h, wt).apply { setMargins(l, t, r, b) }

fun Context.card(p: Pal): LinearLayout = vbox().apply {
    setPadding(dp(16), dp(14), dp(16), dp(14))
    background = shape(p.card, dp(18).toFloat(), p.stroke, dp(1))
}

fun Context.pill(p: Pal, t: String, sel: Boolean, click: () -> Unit): TextView = TextView(this).apply {
    text = t; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
    setPadding(dp(10), dp(11), dp(10), dp(11))
    setTextColor(if (sel) Color.WHITE else p.text)
    background = if (sel) gradShape(p.accent, p.accent2, dp(12).toFloat())
    else shape(p.chip, dp(12).toFloat(), p.stroke, dp(1))
    setOnClickListener { click() }
}

fun Activity.dlg(p: Pal): AlertDialog.Builder = AlertDialog.Builder(
    this,
    if (p.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
)

@Suppress("DEPRECATION")
fun Activity.chrome(p: Pal, root: View) {
    window.setBackgroundDrawable(ColorDrawable(p.bg))
    window.statusBarColor = p.bg
    window.navigationBarColor = p.bg
    window.decorView.systemUiVisibility =
        if (p.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    (root as? ViewGroup)?.clipToPadding = false
    root.setOnApplyWindowInsetsListener { v, ins ->
        v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
        ins
    }
    root.requestApplyInsets()
}

fun fmtBytes(b: Long): String = when {
    b >= (1L shl 30) -> String.format(Locale.getDefault(), "%.1f GB", b / 1073741824.0)
    b >= (1L shl 20) -> String.format(Locale.getDefault(), "%.0f MB", b / 1048576.0)
    else -> String.format(Locale.getDefault(), "%.0f KB", b / 1024.0)
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%02d:%02d", m, sec)
}
