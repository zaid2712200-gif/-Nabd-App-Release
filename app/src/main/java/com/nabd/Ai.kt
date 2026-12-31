package com.nabd

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Command(val action: String, val arg: String, val reply: String, val source: String)

private fun post(url: String, body: JSONObject, vararg headers: Pair<String, String>): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 15000
    c.setRequestProperty("content-type", "application/json")
    headers.forEach { c.setRequestProperty(it.first, it.second) }
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    val code = c.responseCode
    if (code !in 200..299) {
        val detail = c.errorStream?.use { String(it.readBytes()) }.orEmpty()
        error("HTTP $code: $detail")
    }
    return c.inputStream.use { it.readBytes() }
}

private fun obj(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
private fun arr(vararg v: Any) = JSONArray().apply { v.forEach { put(it) } }

class AiClient(private val prefs: Prefs) {
    @Volatile private var lastError = ""
    private val system = """
You are Nabd, a practical Android phone assistant. Speak natural Jordanian Arabic unless the user uses another language.
Understand Jordanian dialect, slang, typos, incomplete speech transcripts, implied intent, context, follow-up references, pronouns and corrections. If the request is ambiguous, ask one short natural question rather than guessing.
Your job is to select one action and provide a short honest status. Never say an action succeeded unless Android confirms it.
Actions:
- open: launch an installed Android app. arg is the app name.
- play: find a song, artist, video or audio content. arg is the exact media search phrase.
- pause: request pause of current media. arg is empty.
- search: search the web for a question, place or topic. arg is the query.
- say: answer or ask one concise clarification when no device action is appropriate.
Important intent rules:
- "شغل فيروز", "اسمع فيروز", "افتح فيروز" mean search for Fairuz music, action play, not launch an app.
- "افتح ببجي" means launch the installed PUBG app, action open. Do not claim you can play the game automatically.
- "العب عني" means explain that game control is not available yet; do not pretend to tap or play.
- If the requested app is not installed, say so briefly and suggest a web search only if useful.
- For sending messages, making purchases, deleting data, payments or other consequential actions, ask for confirmation before action. If no safe action exists, use say.
- Keep replies natural, warm and concise in Jordanian Arabic. Do not mechanically repeat the command. For ordinary questions, respond conversationally and use action=say. For multi-step tasks, describe the first safe step and ask before any irreversible or sensitive action.
Return JSON only, no markdown, in this exact schema:
{"action":"play|pause|search|open|say","arg":"...","reply":"..."}
""".trimIndent()

    suspend fun ask(text: String): Command = withContext(Dispatchers.IO) {
        val recent = Hub.history.value.take(5).reversed().joinToString("\n") { "User: ${it.said}\nNabd: ${it.reply}" }
        val prompt = if (recent.isBlank()) text else "Recent conversation:\n$recent\nCurrent user request: $text"
        attempt("Claude", "claude") { key ->
            val model = prefs["claudeModel", "claude-haiku-5-5"]
            val body = obj("model" to model, "max_tokens" to 350, "system" to system,
                "messages" to arr(obj("role" to "user", "content" to prompt)))
            if (model == "claude-haiku-5-5") {
                body.put("thinking", obj("type" to "disabled"))
                body.put("output_config", obj("effort" to "low"))
            }
            val res = post("https://api.anthropic.com/v1/messages", body,
                "x-api-key" to key, "anthropic-version" to "2023-06-01")
            val content = JSONObject(String(res)).getJSONArray("content")
            (0 until content.length()).map { content.getJSONObject(it) }.first { it.getString("type") == "text" }.getString("text")
        } ?: attempt("Gemini", "gemini") { key ->
            val requestBody = obj(
                "systemInstruction" to obj("parts" to arr(obj("text" to system))),
                "contents" to arr(obj("parts" to arr(obj("text" to prompt))))
            )
            val configured = prefs["geminiModel", "gemini-3.8-flash"].trim()
                .removePrefix("models/")
            val candidates = linkedSetOf<String>().apply {
                if (configured.isNotBlank()) add(configured)
                add("gemini-3.8-flash")
                add("gemini-3.5-flash")
                add("gemini-3.5-flash-lite")
            }
            var responseText: String? = null
            var lastFailure: Exception? = null
            for (model in candidates) {
                try {
                    val res = post(
                        "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
                        requestBody,
                        "x-goog-api-key" to key
                    )
                    val root = JSONObject(String(res))
                    val parts = root.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    responseText = (0 until parts.length()).map { parts.getJSONObject(it) }
                        .firstOrNull { it.has("text") }?.getString("text")
                        ?: error("Gemini رجّع استجابة بدون نص")
                    prefs["geminiModel"] = model
                    break
                } catch (e: Exception) {
                    lastFailure = e
                    if (e.message?.contains("HTTP 404") != true) throw e
                }
            }
            responseText ?: throw (lastFailure ?: IllegalStateException("لم يتم العثور على نموذج Gemini متاح"))
        } ?: offline()
    }

    private fun attempt(name: String, pref: String, call: (String) -> String): Command? {
        val key = prefs[pref]
        if (key.isEmpty()) return null
        return try {
            val raw = call(key).trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            val action = j.getString("action").lowercase()
            require(action in setOf("play", "pause", "search", "open", "say"))
            lastError = ""
            Command(action, j.optString("arg"), j.optString("reply", "تمام، خليني أساعدك"), name)
        } catch (e: Exception) {
            lastError = "$name: ${e.message ?: "فشل الاتصال"}"
            null
        }
    }

    private fun offline(): Command {
        val missing = prefs["claude"].isEmpty() && prefs["gemini"].isEmpty()
        val reply = when {
            missing -> "الذكاء الاصطناعي مش مربوط. أضف مفتاح Gemini أو Claude من الإعدادات."
            lastError.isNotBlank() -> "تعذّر الاتصال: $lastError. افحص المفتاح والإنترنت واسم النموذج."
            else -> "تعذّر الاتصال بخدمة الذكاء الاصطناعي. تأكد من الإنترنت والمفتاح."
        }
        return Command("say", "", reply, "محلي")
    }
}

class Voice(private val context: Context, private val prefs: Prefs) {
    companion object { const val DEFAULT_VOICE_ID = "YCN2uLvOoKxKJtRmeub3" }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ready = false
    private var pendingText = ""
    private lateinit var tts: TextToSpeech
    private var ttsReady = false

    fun availableVoices(): List<String> = if (!ttsReady) emptyList() else runCatching {
        tts.voices.filter { it.locale.language == "ar" }.map { it.name }.distinct().sorted()
    }.getOrDefault(emptyList())

    init {
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            ttsReady = ready
            if (ready) {
                val jordanian = tts.setLanguage(Locale("ar", "JO"))
                if (jordanian == TextToSpeech.LANG_MISSING_DATA || jordanian == TextToSpeech.LANG_NOT_SUPPORTED) tts.language = Locale("ar")
                val selected = prefs["ttsVoice"]
                val voices = runCatching { tts.voices }.getOrNull().orEmpty()
                val voice = voices.firstOrNull { it.name == selected } ?: voices.firstOrNull { it.locale.language == "ar" }
                if (voice != null) runCatching { tts.voice = voice }
                tts.setSpeechRate(prefs["voiceRate", "0.96"].toFloatOrNull()?.coerceIn(.65f, 1.35f) ?: .96f)
                tts.setPitch(prefs["voicePitch", "1.0"].toFloatOrNull()?.coerceIn(.65f, 1.35f) ?: 1.0f)
                if (pendingText.isNotBlank()) {
                    val queued = pendingText; pendingText = ""
                    tts.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "nabd")
                }
            }
        }
    }

    fun speak(text: String) {
        stop()
        if (prefs["voice", "on"] != "on" || text.isBlank()) return
        val key = prefs["eleven"]
        val id = prefs["voiceId", DEFAULT_VOICE_ID]
        if (prefs["voiceEngine", "system"] != "eleven" || key.isEmpty()) return system(text)
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    File(context.cacheDir, "nabd-reply.mp3").apply {
                        writeBytes(post("https://api.elevenlabs.io/v1/text-to-speech/$id?output_format=mp3_22050_32",
                            obj("text" to text, "model_id" to "eleven_flash_v2_5", "language_code" to "ar"), "xi-api-key" to key))
                    }
                }.getOrNull()
            }
            ensureActive()
            if (file == null) system(text) else runCatching {
                val mp = MediaPlayer(); player = mp
                mp.setDataSource(file.path)
                mp.setOnPreparedListener { it.start() }
                mp.setOnCompletionListener { it.release(); if (player === it) player = null }
                mp.setOnErrorListener { failed, _, _ ->
                    if (player === failed) player = null
                    failed.release(); system(text); true
                }
                mp.prepareAsync()
            }.onFailure { system(text) }
        }
    }

    private fun system(text: String) {
        if (!ready) { pendingText = text; return }
        runCatching {
            val selected = prefs["ttsVoice"]
            val voices = tts.voices
            val voice = voices.firstOrNull { it.name == selected } ?: voices.firstOrNull { it.locale.language == "ar" }
            if (voice != null) tts.voice = voice
            tts.setSpeechRate(prefs["voiceRate", "0.96"].toFloatOrNull()?.coerceIn(.65f, 1.35f) ?: .96f)
            tts.setPitch(prefs["voicePitch", "1.0"].toFloatOrNull()?.coerceIn(.65f, 1.35f) ?: 1.0f)
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nabd")
        }
    }

    fun stop() {
        scope.coroutineContext.cancelChildren()
        runCatching { player?.stop(); player?.release() }
        player = null; pendingText = ""; tts.stop()
    }

    fun release() { stop(); tts.shutdown() }
}
