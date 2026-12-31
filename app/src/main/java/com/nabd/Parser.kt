package com.nabd

/** Fast offline command understanding for common Jordanian Arabic and English requests. */
object Parser {
    private val marks = Regex("[\\u064B-\\u0652\\u0640]")

    fun normalize(s: String) = s.lowercase().replace(marks, "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace(Regex("\\s+"), " ").trim()

    private val verbs = listOf(
        "pause" to listOf("اوقف", "وقف", "وقفلي", "وقف التشغيل", "طفي الموسيقى", "طفي الاغنيه", "طفي الاغنية", "اسكت", "pause", "stop", "pause music", "stop music"),
        "play" to listOf("شغل", "شغلي", "شغللي", "سمعني", "شغّل", "اسمع", "play", "شغّللي"),
        "open" to listOf("افتح", "افتحلي", "افتح التطبيق", "شغل تطبيق", "شغللي تطبيق", "وديني على", "روح على", "open", "launch"),
        "search" to listOf("ابحث عن", "ابحث", "دور على", "دورلي على", "فتش عن", "search for", "search"),
    )

    private val apps = mapOf(
        "يوتيوب" to "youtube", "اليوتيوب" to "youtube", "youtube" to "youtube",
        "قوقل" to "google", "جوجل" to "google", "غوغل" to "google", "google" to "google", "بحث جوجل" to "google",
        "متجر بلاي" to "play store", "بلاي ستور" to "play store", "جوجل بلاي" to "play store",
        "واتساب" to "whatsapp", "واتس اب" to "whatsapp", "الواتس" to "whatsapp", "واتس" to "whatsapp",
        "انستا" to "instagram", "انستغرام" to "instagram", "انستقرام" to "instagram", "انستجرام" to "instagram",
        "سناب" to "snapchat", "سناب شات" to "snapchat", "تيك توك" to "tiktok", "تيكتوك" to "tiktok",
        "فيسبوك" to "facebook", "فيس" to "facebook", "تلغرام" to "telegram", "تليجرام" to "telegram",
        "ديسكورد" to "discord", "discord" to "discord", "كاب كت" to "capcut", "كاب كتت" to "capcut", "capcut" to "capcut",
        "نتفلكس" to "netflix", "نتفليكس" to "netflix", "netflix" to "netflix",
        "تويتر" to "x", "اكس" to "x", "x" to "x", "شات جي بي تي" to "chatgpt", "chatgpt" to "chatgpt",
        "كروم" to "chrome", "جوجل كروم" to "chrome", "خرائط" to "maps", "الخرائط" to "maps", "جوجل مابس" to "maps", "خرائط جوجل" to "maps",
        "سبوتيفاي" to "spotify", "جيميل" to "gmail", "جي ميل" to "gmail", "ايميل" to "gmail",
        "الكاميرا" to "camera", "كاميرا" to "camera", "الاعدادات" to "settings", "الضبط" to "settings",
        "الهاتف" to "phone", "الاتصال" to "phone", "الرسائل" to "messages",
        // Popular game aliases. Other installed games are resolved by launcher label.
        "ببجي" to "pubg", "ببجي موبايل" to "pubg mobile", "ببجي نيو ستيت" to "pubg new state",
        "فري فاير" to "free fire", "فري فاير ماكس" to "free fire max",
        "كول اوف ديوتي" to "call of duty", "كول اوف ديوتي موبايل" to "call of duty mobile",
        "روبلكس" to "roblox", "روبلوكس" to "roblox",
        "ماينكرافت" to "minecraft", "ماين كرافت" to "minecraft",
        "فورتنايت" to "fortnite", "فورت نايت" to "fortnite",
        "كلاش اوف كلانس" to "clash of clans", "كلاش رويال" to "clash royale",
        "براول ستارز" to "brawl stars", "بروول ستارز" to "brawl stars",
        "موبايل ليجند" to "mobile legends", "موبايل ليجندز" to "mobile legends",
        "جينشن امباكت" to "genshin impact", "جينشين امباكت" to "genshin impact",
        "فيفا" to "ea sports fc mobile", "اف سي موبايل" to "ea sports fc mobile",
        "اي فوتبول" to "efootball", "بيس" to "efootball",
        "اسفلت" to "asphalt", "اسفلت ٩" to "asphalt 9",
        "امونج اس" to "among us", "امونغ اس" to "among us",
        "ستامبل غايز" to "stumble guys", "سوبواي سيرفرز" to "subway surfers",
        "تيمبل رن" to "temple run",
    )

    private val mediaNames = setOf("فيروز", "ام كلثوم", "أم كلثوم", "عبد الحليم", "وديع الصافي", "صباح", "ماجدة الرومي")

    fun appName(name: String) = normalize(name).let { apps[it] ?: it }

    fun parse(text: String): Command? {
        var original = text.replace(marks, "").trim()
        original = original.replace(Regex("^(يا\\s+)?نبض[،, ]*"), "").trim()
        val s = normalize(original)
        if (s.isBlank()) return null

        // Explicit app-launch wording wins over the generic "شغّل" media verb.
        val launchPrefix = listOf("شغل تطبيق ", "شغللي تطبيق ", "افتح التطبيق ", "افتح تطبيق ")
            .firstOrNull { s.startsWith(it) }
        if (launchPrefix != null) {
            val target = original.drop(launchPrefix.length).trim()
            if (target.isNotBlank()) return Command("open", target, "بحاول أفتح $target", "محلي")
        }

        // Common artist requests are media searches, not app launches.
        if (mediaNames.any { normalize(it) == s || s.startsWith(normalize(it) + " ") }) {
            return Command("play", original, "بدورلك على $original على يوتيوب", "محلي")
        }

        for ((action, words) in verbs) {
            val verb = words.firstOrNull { s == it || s.startsWith("$it ") } ?: continue
            val arg = original.drop(verb.length).trim().trimStart('،', ',', ':')
            if (action == "pause") {
                if (arg.isNotBlank() && arg.split(' ').size > 2) return null
                return Command("pause", "", "بحاول أوقف التشغيل", "محلي")
            }
            if (arg.isBlank()) return null
            val reply = when (action) {
                "play" -> "بدورلك على $arg"
                "open" -> "بحاول أفتح $arg"
                else -> "ببحث عن $arg"
            }
            return Command(action, arg, reply, "محلي")
        }
        return null
    }
}
