package com.cosmy.rec

import android.content.Context

/** Todas as configurações do app (SharedPreferences, leitura barata). */
class Prefs(c: Context) {
    val sp = c.applicationContext.getSharedPreferences("cosmy", Context.MODE_PRIVATE)

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)
    private fun s(k: String, d: String) = sp.getString(k, d) ?: d
    private fun putB(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun putI(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    private fun putS(k: String, v: String) = sp.edit().putString(k, v).apply()

    var auto: Boolean
        get() = b("auto", true)
        set(v) = putB("auto", v)
    var profile: String
        get() = s("profile", "LIGHT")
        set(v) = putS("profile", v)
    var res: Int
        get() = i("res", 720)
        set(v) = putI("res", v)
    var fps: Int
        get() = i("fps", 30)
        set(v) = putI("fps", v)
    var kbps: Int
        get() = i("kbps", 4000)
        set(v) = putI("kbps", v)
    var codec: String
        get() = s("codec", "avc")
        set(v) = putS("codec", v)
    var audio: String // none | internal | mic | both
        get() = s("audio", "internal")
        set(v) = putS("audio", v)
    var volInt: Int
        get() = i("volInt", 100)
        set(v) = putI("volInt", v)
    var volMic: Int
        get() = i("volMic", 100)
        set(v) = putI("volMic", v)
    var audioKbps: Int // 0 = automático pelo perfil
        get() = i("audioKbps", 0)
        set(v) = putI("audioKbps", v)
    var theme: String // auto | dark | light
        get() = s("theme", "auto")
        set(v) = putS("theme", v)
    var bubbleAlpha: Int
        get() = i("bubbleAlpha", 90)
        set(v) = putI("bubbleAlpha", v)
    var bubbleCompact: Boolean
        get() = b("bubbleCompact", false)
        set(v) = putB("bubbleCompact", v)
    var bx: Int
        get() = i("bx", 12)
        set(v) = putI("bx", v)
    var by: Int
        get() = i("by", 300)
        set(v) = putI("by", v)
    var shotFmt: String // png | jpeg
        get() = s("shotFmt", "png")
        set(v) = putS("shotFmt", v)

    fun putMeta(name: String, fps: Int, kbps: Int) = putS("m_$name", "$fps|$kbps")
    fun getMeta(name: String): Pair<Int, Int>? {
        val v = sp.getString("m_$name", null) ?: return null
        val p = v.split("|")
        return if (p.size == 2) Pair(p[0].toIntOrNull() ?: 0, p[1].toIntOrNull() ?: 0) else null
    }
}
