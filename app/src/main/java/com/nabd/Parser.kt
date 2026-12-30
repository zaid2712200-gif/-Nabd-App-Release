package com.nabd

/** Offline understanding of the common commands (Jordanian and standard Arabic, plus English). */
object Parser {
    private val marks = Regex("[\\u064B-\\u0652\\u0640]")

    fun normalize(s: String) = s.lowercase().replace(marks, "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').trim()

    private val verbs = listOf(
        "pause" to listOf("اوقف", "وقف", "وقفلي", "طفي الاغنيه", "طفي الاغنية", "pause", "stop"),
        "play" to listOf("شغل", "شغلي", "شغللي", "سمعني", "play"),
        "open" to listOf("افتح", "افتحلي", "open"),
        "search" to listOf("ابحث عن", "ابحث", "دور على", "دورلي على", "search for", "search"),
    )

    private val apps = mapOf(
        "يوتيوب" to "youtube", "واتساب" to "whatsapp", "واتس اب" to "whatsapp", "الواتس" to "whatsapp",
        "انستا" to "instagram", "انستغرام" to "instagram", "انستقرام" to "instagram", "سناب" to "snapchat",
        "سناب شات" to "snapchat", "تيك توك" to "tiktok", "فيسبوك" to "facebook", "تلغرام" to "telegram",
        "تليجرام" to "telegram", "كروم" to "chrome", "خرائط" to "maps", "الخرائط" to "maps", "سبوتيفاي" to "spotify",
    )

    fun appName(name: String) = normalize(name).let { apps[it] ?: it }

    fun parse(text: String): Command? {
        // Alef folding keeps the length once diacritics are gone, so offsets match the original words.
        val original = text.replace(marks, "").trim().removePrefix("يا نبض").removePrefix("نبض").trim()
        val s = normalize(original)
        for ((action, words) in verbs) {
            val verb = words.firstOrNull { s == it || s.startsWith("$it ") } ?: continue
            val arg = original.drop(verb.length).trim()
            // Longer "stop ..." sentences may mean something else (an alarm, a download): let the AI decide.
            if (action == "pause" && arg.split(' ').size > 2) return null
            if (action != "pause" && action != "play" && arg.isEmpty()) return null
            val reply = when (action) {
                "pause" -> "أوقفت التشغيل"
                "play" -> "أشغّل لك $arg".trim()
                "open" -> "أفتح $arg"
                else -> "أبحث لك"
            }
            return Command(action, arg, reply, "محلي")
        }
        return null
    }
}
