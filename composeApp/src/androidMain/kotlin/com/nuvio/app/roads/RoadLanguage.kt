package com.nuvio.app.roads

import java.util.Locale

/** The two-letter codes shared road maps are marked with. */
object RoadLanguage {
    private val code = Regex("[a-z]{2}")

    /** The language the app is in. */
    val current: String get() = when (val l = Locale.getDefault().language) { "iw" -> "he"; "in" -> "id"; "nb", "nn" -> "no"; else -> l.takeIf(code::matches) ?: "en" }

    /** The country the viewer's language is spoken in: the app's own setting, or else the device's. Empty when neither says. */
    val country: String
        get() = Locale.getDefault().let { l ->
            l.country.ifEmpty { android.content.res.Resources.getSystem().configuration.locales[0].let { if (it.language == l.language) it.country else "" } }
        }

    fun parse(value: Any?): String? = (value as? String)?.takeIf(code::matches)

    /** What the viewer calls it, such as Spanish. */
    fun name(lang: String): String = Locale.getDefault().let { l -> Locale.forLanguageTag(lang).getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) } }

    /** What its own speakers call it, such as Español. */
    fun ownName(lang: String): String = java.util.Locale.forLanguageTag(lang).let { own -> own.getDisplayLanguage(own).replaceFirstChar { it.titlecase(own) } }
}
