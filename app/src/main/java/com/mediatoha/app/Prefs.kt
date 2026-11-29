package com.mediatoha.app

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.media.audiofx.Equalizer
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.Locale

object Prefs {
    private var sp: SharedPreferences? = null
    fun init(c: Context) {
        if (sp == null) sp = (c.applicationContext ?: c).getSharedPreferences("mt", Context.MODE_PRIVATE)
    }
    private fun s(): SharedPreferences = sp!!

    var lang: String
        get() = s().getString("lang", "auto") ?: "auto"
        set(v) { s().edit().putString("lang", v).apply() }

    var eqDb: List<Int>
        get() = (s().getString("eq", "") ?: "").split(",").mapNotNull { it.toIntOrNull() }
            .let { if (it.size == 5) it else List(5) { 0 } }
        set(v) { s().edit().putString("eq", v.joinToString(",")).apply() }

    var lastQ: List<String>
        get() = (s().getString("lastq", "") ?: "").split("|").filter { it.isNotBlank() }
        set(v) { s().edit().putString("lastq", v.joinToString("|")).apply() }

    var queue: String
        get() = s().getString("queue", "") ?: ""
        set(v) { s().edit().putString("queue", v).apply() }

    var lastUpdateCheck: Long
        get() = s().getLong("upd_check", 0L)
        set(v) { s().edit().putLong("upd_check", v).apply() }

    var keepPlaying: Boolean
        get() = s().getBoolean("keep", false)
        set(v) { s().edit().putBoolean("keep", v).apply() }

    var theme: String
        get() = (s().getString("theme", "neon") ?: "neon").let { if (it == "dark" || it == "light") it else "neon" }
        set(v) { s().edit().putString("theme", v).apply() }

    var region: String
        get() = s().getString("region", "") ?: ""
        set(v) { s().edit().putString("region", v).apply() }

    /** "uk" or "es": the language the UI actually uses (auto = phone language, fallback uk). */
    fun uiLang(): String {
        val l = lang
        if (l != "auto") return l
        val sys = Resources.getSystem().configuration.locales[0].language
        return if (sys == "es") "es" else "uk"
    }
}

fun wrapLocale(base: Context): Context {
    Prefs.init(base)
    val l = Prefs.lang
    if (l == "auto") return base
    val loc = Locale.forLanguageTag(l)
    Locale.setDefault(loc)
    val cfg = Configuration(base.resources.configuration)
    cfg.setLocale(loc)
    return base.createConfigurationContext(cfg)
}

/** 5-band equalizer attached to the ExoPlayer audio session (service and UI share this process). */
object EqController {
    private var eq: Equalizer? = null

    fun attach(sessionId: Int) {
        release()
        try {
            val e = Equalizer(0, sessionId)
            e.enabled = true
            eq = e
            apply(Prefs.eqDb)
        } catch (_: Throwable) {
        }
    }

    fun apply(levelsDb: List<Int>) {
        val e = eq ?: return
        try {
            val range = e.bandLevelRange
            val n = minOf(e.numberOfBands.toInt(), levelsDb.size)
            for (i in 0 until n) {
                val mb = (levelsDb[i] * 100).coerceIn(range[0].toInt(), range[1].toInt())
                e.setBandLevel(i.toShort(), mb.toShort())
            }
        } catch (_: Throwable) {
        }
    }

    fun release() {
        try { eq?.release() } catch (_: Throwable) {}
        eq = null
    }
}

/** One-way channel service -> UI for short messages (shown as a Snackbar while the app is open). */
object Notice {
    val flow = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    fun post(res: Int) { flow.tryEmit(res) }
}
