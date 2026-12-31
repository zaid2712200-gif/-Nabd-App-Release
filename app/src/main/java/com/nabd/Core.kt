package com.nabd

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase(val label: String) { IDLE("جاهز"), LISTENING("أسمعك"), WORKING("ينفّذ"), PLAYING("يفتح المحتوى"), PAUSED("أوقف"), ERROR("تعذّر") }
data class Status(val phase: Phase = Phase.IDLE, val note: String = "قل ما تريد", val link: String = "محلي")
data class Turn(val said: String, val reply: String, val source: String, val millis: Long)

object Hub {
    val status = MutableStateFlow(Status())
    val level = MutableStateFlow(0f)
    val history = MutableStateFlow(emptyList<Turn>())
}

class Prefs(c: Context) {
    private val p = c.getSharedPreferences("nabd", Context.MODE_PRIVATE)
    private val secretKeys = setOf("claude", "gemini", "eleven")
    private val alias = "nabd.api-keys.aes"

    operator fun get(k: String, d: String = ""): String {
        val stored = p.getString(k, null) ?: return d
        if (k !in secretKeys) return stored.ifBlank { d }
        if (!stored.startsWith("enc:")) { set(k, stored); return stored }
        return runCatching {
            val parts = stored.removePrefix("enc:").split(":", limit = 2)
            val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
            val bytes = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes), Charsets.UTF_8)
        }.getOrDefault("").ifBlank { d }
    }

    operator fun set(k: String, v: String) {
        val value = if (k in secretKeys && v.isNotBlank()) runCatching {
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
            val iv = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)
            val encrypted = android.util.Base64.encodeToString(cipher.doFinal(v.trim().toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
            "enc:$iv:$encrypted"
        }.getOrElse { return } else v.trim()
        p.edit().putString(k, value).apply()
    }

    private fun secretKey(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
            alias,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}

fun Context.hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

class Agent private constructor(private val app: Context) {
    val prefs = Prefs(app)
    private val ai = AiClient(prefs)
    private val voice = Voice(app, prefs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private var job: Job? = null
    private var retried = false
    private var speechLanguage = "ar-JO"
    private var triedArabicFallback = false

    private fun show(p: Phase, note: String) { Hub.status.value = Hub.status.value.copy(phase = p, note = note) }
    fun previewVoice() = voice.speak("مرحباً، أنا نبض. صوتي جاهز. كيف أقدر أساعدك؟")
    fun voiceOptions() = voice.availableVoices()
    fun say(text: String) = voice.speak(text)
    fun isSpeaking() = voice.isSpeaking()
    fun testAiConnection() {
        job?.cancel()
        job = scope.launch {
            voice.stop()
            show(Phase.WORKING, "جاري فحص اتصال الذكاء الاصطناعي…")
            val result = ai.testConnection()
            val connected = result.source != "محلي"
            val message = if (connected) "الاتصال ناجح عبر ${result.source}" else result.reply
            show(if (connected) Phase.IDLE else Phase.ERROR, message)
            voice.speak(message)
        }
    }

    fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(app)) return show(Phase.ERROR, "التعرّف على الصوت غير متاح، اكتب الأمر")
        if (!app.hasMic()) return show(Phase.ERROR, "اسمح باستخدام المايك من داخل التطبيق")
        job?.cancel(); voice.stop(); retried = false
        speechLanguage = prefs["lang", "ar-JO"]
        triedArabicFallback = false
        show(Phase.LISTENING, "تكلّم الآن"); start()
    }

    private fun start() {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(app).also {
            it.setRecognitionListener(listener); recognizer = it
        }
        r.cancel()
        runCatching {
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLanguage)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3))
        }.onFailure {
            drop()
            show(Phase.ERROR, "تعذّر بدء الاستماع. تأكد من خدمة التعرف على الكلام والميكروفون.")
        }
    }

    private fun drop() { recognizer?.destroy(); recognizer = null; Hub.level.value = 0f }

    private val listener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            Hub.level.value = 0f
            val text = r.first()
            if (text.isBlank()) show(Phase.ERROR, "ما التقطت كلامك، جرّب مرة ثانية") else run(text)
        }
        override fun onPartialResults(r: Bundle?) { r.first().let { if (it.isNotBlank()) show(Phase.LISTENING, it) } }
        override fun onRmsChanged(v: Float) { Hub.level.value = ((v + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onError(code: Int) {
            drop()
            if ((code == 12 || code == 13) && speechLanguage != "ar" && !triedArabicFallback) {
                speechLanguage = "ar"
                triedArabicFallback = true
                scope.launch { delay(300); if (Hub.status.value.phase == Phase.LISTENING) start() }
                return
            }
            if (!retried && (code == 5 || code == 8 || code == 11)) {
                retried = true
                scope.launch { delay(500); if (Hub.status.value.phase == Phase.LISTENING) start() }
                return
            }
            show(Phase.ERROR, when (code) {
                1, 2 -> "تأكد من الإنترنت"
                6, 7 -> "ما سمعتك منيح، قرّب من المايك وحاول"
                9 -> "صلاحية المايك مرفوضة"
                12, 13 -> "لغة التعرّف غير متاحة على الجهاز"
                else -> "خدمة الصوت لا تستجيب ($code)"
            })
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() { Hub.level.value = 0f }
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun Bundle?.first() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    fun stop() {
        job?.cancel()
        job = null
        voice.stop()
        show(Phase.IDLE, "تم إيقاف المهمة")
    }
    fun run(text: String) {
        if (text.isBlank()) return
        job?.cancel()
        job = scope.launch {
            val started = System.currentTimeMillis()
            show(Phase.WORKING, text)
            // Explicit launch commands are deterministic: opening an app should work
            // even without an AI key and must not depend on a model guessing the intent.
            val local = Parser.parse(text)
            val cloud = if (local?.action == "open") local else ai.ask(text)
            val cmd = if (cloud.source == "محلي") local ?: cloud else cloud
            Hub.status.value = Hub.status.value.copy(link = cmd.source)
            val result = runCatching { execute(cmd) }
            val phase = result.getOrElse {
                show(Phase.ERROR, "ما قدرت أنفّذ الأمر: ${it.message ?: "تأكد من التطبيق والصلاحيات"}")
                Phase.ERROR
            }
            val reply = if (phase == Phase.ERROR) Hub.status.value.note else cmd.reply
            if (phase != Phase.ERROR) show(phase, reply)
            Hub.history.value = (listOf(Turn(text, reply, cmd.source, System.currentTimeMillis() - started)) + Hub.history.value).take(10)
            voice.speak(reply)
        }
    }

    private fun execute(c: Command): Phase {
        fun open(i: Intent) = app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun youtube(query: String) = open(Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))))
        fun webSearch(query: String) = open(Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))))

        return when (c.action) {
            "play" -> { youtube(c.arg); Phase.PLAYING }
            "pause" -> {
                val audio = app.getSystemService(AudioManager::class.java)
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach {
                    audio.dispatchMediaKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_MEDIA_PAUSE))
                }
                Phase.PAUSED
            }
            "search" -> { webSearch(c.arg); Phase.IDLE }
            "open" -> {
                val intent = findApp(c.arg)
                if (intent != null) { open(intent); Phase.IDLE }
                else { webSearch(c.arg); Phase.IDLE }
            }
            else -> Phase.IDLE
        }
    }

    private fun findApp(name: String): Intent? {
        val wanted = Parser.appName(name)
        if (wanted.isBlank()) return null
        val pm = app.packageManager

        // Prefer stable package IDs for popular apps: launcher labels vary by
        // device language, manufacturer and Android version.
        val packages = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "google" to listOf("com.google.android.googlequicksearchbox"),
            "chrome" to listOf("com.android.chrome"),
            "whatsapp" to listOf("com.whatsapp"),
            "instagram" to listOf("com.instagram.android"),
            "snapchat" to listOf("com.snapchat.android"),
            "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            "facebook" to listOf("com.facebook.katana"),
            "telegram" to listOf("org.telegram.messenger"),
            "maps" to listOf("com.google.android.apps.maps"),
            "gmail" to listOf("com.google.android.gm"),
            "spotify" to listOf("com.spotify.music"),
            "discord" to listOf("com.discord"),
            "netflix" to listOf("com.netflix.mediaclient"),
            "x" to listOf("com.twitter.android"),
            "chatgpt" to listOf("com.openai.chatgpt"),
            "play store" to listOf("com.android.vending"),
            "capcut" to listOf("com.lemon.lvoverseas", "com.lemon.lv"),
            "camera" to listOf("com.android.camera2", "com.google.android.GoogleCamera"),
            "pubg" to listOf("com.tencent.ig", "com.pubg.imobile"),
            "pubg mobile" to listOf("com.tencent.ig", "com.pubg.imobile"),
            "pubg new state" to listOf("com.pubg.newstate"),
            "free fire" to listOf("com.dts.freefireth", "com.dts.freefiremax"),
            "free fire max" to listOf("com.dts.freefiremax"),
            "call of duty" to listOf("com.activision.callofduty.shooter"),
            "call of duty mobile" to listOf("com.activision.callofduty.shooter"),
            "roblox" to listOf("com.roblox.client"),
            "minecraft" to listOf("com.mojang.minecraftpe"),
            "fortnite" to listOf("com.epicgames.fortnite"),
            "clash of clans" to listOf("com.supercell.clashofclans"),
            "clash royale" to listOf("com.supercell.clashroyale"),
            "brawl stars" to listOf("com.supercell.brawlstars"),
            "mobile legends" to listOf("com.mobile.legends"),
            "genshin impact" to listOf("com.miHoYo.GenshinImpact"),
            "ea sports fc mobile" to listOf("com.ea.gp.fifamobile"),
            "efootball" to listOf("com.konami.pesam"),
            "asphalt 9" to listOf("com.gameloft.android.ANMP.GloftA9HM"),
            "among us" to listOf("com.innersloth.spacemafia"),
            "stumble guys" to listOf("com.kitkagames.fallbuddies"),
            "subway surfers" to listOf("com.kiloo.subwaysurf")
        )
        packages[wanted]?.forEach { packageName ->
            pm.getLaunchIntentForPackage(packageName)?.let { return it }
        }

        // Fall back to installed launcher labels for apps not in the catalog.
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).map { Parser.normalize(it.loadLabel(pm).toString()) to it.activityInfo.packageName }
        val match = apps.firstOrNull { it.first == wanted }
            ?: apps.firstOrNull { it.first.contains(wanted) || wanted.contains(it.first) }
        return match?.let { pm.getLaunchIntentForPackage(it.second) }
    }

    companion object {
        @Volatile private var instance: Agent? = null
        fun get(c: Context) = instance ?: synchronized(this) {
            instance ?: Agent(c.applicationContext).also { instance = it }
        }
    }
}

class AgentViewModel(app: Application) : AndroidViewModel(app) {
    private val agent = Agent.get(app)
    val prefs = agent.prefs
    val status = Hub.status
    fun listen() = agent.listen()
    fun run(text: String) = agent.run(text)
    fun stop() = agent.stop()
    fun previewVoice() = agent.previewVoice()
    fun voiceOptions() = agent.voiceOptions()
    fun testAiConnection() = agent.testAiConnection()
}
