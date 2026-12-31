package com.nabd

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

val Cairo = FontFamily.SansSerif

private val NabdRed = Color(0xFFE5220F)
private val Panel = Color(0xFF111214)
private val Muted = Color(0xFFAAAEB6)

class MainActivity : ComponentActivity() {
    private val vm: AgentViewModel by viewModels()
    private var afterMic: (() -> Unit)? = null
    private var startOverlayAfterPermission = false
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterMic?.invoke()
        afterMic = null
    }

    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (startOverlayAfterPermission) {
            startOverlayAfterPermission = false
            if (Settings.canDrawOverlays(this)) withMic { startOverlayService() }
        }
    }

    private fun startOverlayService() {
        val service = Intent(this, OverlayService::class.java)
        stopService(service)
        startForegroundService(service)
    }

    private fun withMic(action: () -> Unit) {
        if (hasMic()) action() else { afterMic = action; mic.launch(Manifest.permission.RECORD_AUDIO) }
    }

    private fun listen() = withMic { vm.listen() }

    private fun overlay(on: Boolean) {
        val service = Intent(this, OverlayService::class.java)
        when {
            !on -> stopService(service)
            Settings.canDrawOverlays(this) -> withMic { startOverlayService() }
            else -> {
                startOverlayAfterPermission = true
                overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(darkColorScheme(
                    primary = NabdRed, onPrimary = Color.White, background = Color(0xFF08090A),
                    surface = Panel, onSurface = Color.White, secondary = Color(0xFFFFA53D)
                )) {
                    ProvideTextStyle(TextStyle(fontFamily = Cairo, color = Color.White)) {
                        var settings by rememberSaveable { mutableStateOf(false) }
                        var intro by rememberSaveable { mutableStateOf(savedInstanceState == null) }
                        BackHandler(settings) { settings = false }
                        Column(
                            Modifier.fillMaxSize().background(Color(0xFF08090A)).safeDrawingPadding()
                                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF32120F)), contentAlignment = Alignment.Center) {
                                        Text("ن", color = NabdRed, fontSize = 24.sp, fontWeight = FontWeight.Black)
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy((-3).dp)) {
                                        Text("نبض", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                                        Text("مساعدك الذكي", color = Muted, fontSize = 11.sp)
                                    }
                                }
                                TextButton(onClick = { settings = !settings }) {
                                    Text(if (settings) "الرئيسية" else "الإعدادات", color = Color.White)
                                }
                            }
                            if (settings) SettingsScreen() else Home()
                            Text("NABD  •  إصدار 2.4", color = Color(0xFF666A72), fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                        }
                        if (intro) Intro { intro = false }
                    }
                }
            }
        }
    }

    @Composable
    private fun Home() {
        val s by vm.status.collectAsState()
        val history by Hub.history.collectAsState()
        var text by rememberSaveable { mutableStateOf("") }
        var info by rememberSaveable { mutableStateOf(false) }

        VideoHero(s.phase.label)

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("خلّي نبض يتولّى المهمة", fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text("احكي معه بالعربي أو اكتب طلبك. نبض يفهم الأمر وينفّذه على هاتفك.", color = Muted, fontSize = 13.sp)
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("اكتب أمرك", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("مثلاً: افتح يوتيوب أو ابحث عن أخبار التقنية", color = Color.Gray, fontSize = 12.sp) },
                    shape = RoundedCornerShape(16.dp), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) { vm.run(text.trim()); text = "" } }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NabdRed, unfocusedBorderColor = Color(0xFF37393E),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        cursorColor = NabdRed
                    )
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { vm.run(text.trim()); text = "" }, enabled = text.isNotBlank(),
                        modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(15.dp)
                    ) { Text("إرسال الأمر", fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = { listen() }, modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, NabdRed)
                    ) { Text("تكلّم مع نبض", color = Color.White, fontWeight = FontWeight.Bold) }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("جرّب أمراً", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { info = !info }) { Text("حالة الاتصال", color = Muted, fontSize = 12.sp) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("افتح يوتيوب", "شغّل فيروز", "أوقف الموسيقى", "ابحث عن أخبار التقنية").forEach { example ->
                SuggestionChip(
                    onClick = { vm.run(example) },
                    label = { Text(example, color = Color.White, fontSize = 12.sp) },
                    colors = SuggestionChipDefaults.suggestionChipColors(containerColor = Panel)
                )
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF171113)), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiveOrb(Modifier.size(34.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("أكثر من مجرد سؤال", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("ابدأ بطلب بسيط، ونبض يحاول تنفيذ المهمة.", color = Muted, fontSize = 11.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapabilityTile("⌘", "تحكّم", "افتح التطبيقات وشغّل الوسائط", Modifier.weight(1f))
                    CapabilityTile("◉", "تحدّث", "اسأل واكتب بالعربية", Modifier.weight(1f))
                    CapabilityTile("↗", "تخصيص", "اختر صوتك ومزوّد الذكاء", Modifier.weight(1f))
                }
            }
        }

        if (info) {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("مصدر الذكاء الاصطناعي: ${s.link}", color = Muted, fontSize = 12.sp)
                    Text("الحالة: ${s.phase.label}", fontWeight = FontWeight.Bold)
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(24.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LiveOrb(Modifier.size(76.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("حالة نبض الآن", color = Muted, fontSize = 11.sp)
                    Text(s.phase.label, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(s.note, color = Muted, fontSize = 12.sp, maxLines = 2)
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.phase == Phase.ERROR) Color(0xFFFFB547) else Color(0xFF48C78E)))
            }
        }

        if (history.isNotEmpty()) {
            Text("آخر الأوامر", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            history.forEach { turn ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(turn.said, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(turn.reply, color = Muted, fontSize = 12.sp)
                        Text("${turn.source}  •  ${"%.1f".format(turn.millis / 1000f)} ثانية", color = Color(0xFF747983), fontSize = 10.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun VideoHero(status: String) {
        var videoView by remember { mutableStateOf<VideoView?>(null) }
        DisposableEffect(Unit) {
            onDispose { videoView?.stopPlayback(); videoView = null }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151011)), shape = RoundedCornerShape(26.dp)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            videoView = this
                            setVideoURI(Uri.parse("android.resource://${ctx.packageName}/${R.raw.nabd_intro}"))
                            setOnPreparedListener { media ->
                                media.isLooping = true
                                media.setVolume(0f, 0f)
                                start()
                            }
                            setOnErrorListener { _, _, _ -> true }
                        }
                    },
                    modifier = Modifier.width(112.dp).height(178.dp).clip(RoundedCornerShape(18.dp))
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = Color(0xFF32120F), shape = RoundedCornerShape(50)) {
                        Text("مساعد عربي ذكي", modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), color = Color(0xFFFF9A78), fontSize = 10.sp)
                    }
                    Text("نبض أقرب إلك", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("صوت، فهم، وتنفيذ للأوامر من مكان واحد.", color = Muted, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        LiveOrb(Modifier.size(38.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("${status}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("يعمل على جهازك", fontSize = 10.sp, color = Muted)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SettingsScreen() {
        var voice by rememberSaveable { mutableStateOf(vm.prefs["voice", "on"] == "on") }
        var claude by remember { mutableStateOf(vm.prefs["claude"]) }
        var gemini by remember { mutableStateOf(vm.prefs["gemini"]) }
        var eleven by remember { mutableStateOf(vm.prefs["eleven"]) }
        var voiceId by remember { mutableStateOf(vm.prefs["voiceId", Voice.DEFAULT_VOICE_ID]) }
        var wakeEnabled by rememberSaveable { mutableStateOf(vm.prefs["wakeEnabled", "on"] == "on") }
        var engine by rememberSaveable { mutableStateOf(vm.prefs["voiceEngine", "system"]) }
        var ttsVoice by rememberSaveable { mutableStateOf(vm.prefs["ttsVoice"]) }
        var rate by rememberSaveable { mutableFloatStateOf(vm.prefs["voiceRate", "0.96"].toFloatOrNull() ?: .96f) }
        var pitch by rememberSaveable { mutableFloatStateOf(vm.prefs["voicePitch", "1.0"].toFloatOrNull() ?: 1f) }
        var advanced by rememberSaveable { mutableStateOf(false) }
        var voiceMenu by remember { mutableStateOf(false) }
        var voices by remember { mutableStateOf(vm.voiceOptions()) }
        LaunchedEffect(Unit) {
            repeat(12) {
                delay(500)
                val found = vm.voiceOptions()
                if (found.isNotEmpty()) { voices = found; return@LaunchedEffect }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("إعدادات نبض", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("تحكّم بالصوت، خدمات الذكاء الاصطناعي، والفقاعة العائمة.", color = Muted, fontSize = 12.sp)
            }
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الصوت والردود", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Toggle("الرد على الأوامر صوتياً", voice) { voice = it; vm.prefs["voice"] = if (it) "on" else "off" }
                    Text("اختر صوت الهاتف العربي أو صوت ElevenLabs. إذا تعذّر الصوت الخارجي، يرجع نبض تلقائياً لصوت الهاتف.", color = Muted, fontSize = 11.sp)
                    Text("مصدر الصوت", color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = engine == "system", onClick = { engine = "system"; vm.prefs["voiceEngine"] = engine }, label = { Text("صوت الهاتف") })
                        FilterChip(selected = engine == "eleven", onClick = { engine = "eleven"; vm.prefs["voiceEngine"] = engine }, label = { Text("ElevenLabs") })
                    }
                    if (engine == "system") {
                        Text("الصوت العربي المتاح على جهازك", color = Muted, fontSize = 12.sp)
                        OutlinedButton(onClick = { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }, modifier = Modifier.fillMaxWidth()) {
                            Text("تنزيل أو إدارة الأصوات العربية", color = Color.White)
                        }
                        Box {
                            OutlinedButton(onClick = { voices = vm.voiceOptions(); voiceMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(voices.firstOrNull { it == ttsVoice } ?: if (voices.isEmpty()) "الصوت العربي الافتراضي للجهاز" else "اختر صوتاً عربياً", color = Color.White)
                            }
                            DropdownMenu(expanded = voiceMenu, onDismissRequest = { voiceMenu = false }) {
                                DropdownMenuItem(text = { Text("الصوت العربي الافتراضي") }, onClick = { ttsVoice = ""; vm.prefs["ttsVoice"] = ""; voiceMenu = false })
                                voices.forEach { name ->
                                    DropdownMenuItem(text = { Text(name) }, onClick = { ttsVoice = name; vm.prefs["ttsVoice"] = name; voiceMenu = false })
                                }
                            }
                        }
                        Text("سرعة الكلام: ${"%.2f".format(rate)}", color = Muted, fontSize = 12.sp)
                        Slider(value = rate, onValueChange = { rate = it; vm.prefs["voiceRate"] = it.toString() }, valueRange = .65f..1.35f)
                        Text("حدة الصوت: ${"%.2f".format(pitch)}", color = Muted, fontSize = 12.sp)
                        Slider(value = pitch, onValueChange = { pitch = it; vm.prefs["voicePitch"] = it.toString() }, valueRange = .65f..1.35f)
                    } else {
                        OutlinedTextField(value = eleven, onValueChange = { eleven = it; vm.prefs["eleven"] = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("مفتاح ElevenLabs API") }, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = voiceId, onValueChange = { voiceId = it; vm.prefs["voiceId"] = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Voice ID") }, shape = RoundedCornerShape(14.dp))
                    }
                    OutlinedButton(onClick = { vm.previewVoice() }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("🔊 تجربة الصوت المختار", color = Color.White)
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الفقاعة والاستماع إلى كلمة نبض", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("شغّل الفقاعة وامنح إذن الميكروفون والظهور فوق التطبيقات. الاستماع يعمل فقط والشاشة مضاءة والهاتف مفتوح، ويتوقف عند القفل أو إطفاء الشاشة.", color = Muted, fontSize = 11.sp)
                    Toggle("تفعيل كلمة التنبيه «نبض»", wakeEnabled) {
                        wakeEnabled = it
                        vm.prefs["wakeEnabled"] = if (it) "on" else "off"
                        sendBroadcast(Intent(NABD_WAKE_SETTING_CHANGED).setPackage(packageName))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { overlay(true) }, modifier = Modifier.weight(1f)) { Text("تشغيل الفقاعة") }
                        OutlinedButton(onClick = { overlay(false) }, modifier = Modifier.weight(1f)) { Text("إيقافها", color = Color.White) }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("مزودو الذكاء الاصطناعي", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("الأوامر الأساسية مثل فتح التطبيقات تعمل دون مفتاح AI. أضف مفتاحاً صالحاً للمحادثة والأسئلة.", color = Muted, fontSize = 11.sp)
                    OutlinedButton(onClick = { vm.testAiConnection() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Text("اختبار اتصال الذكاء الاصطناعي", color = Color.White)
                    }
                    OutlinedTextField(value = claude, onValueChange = { claude = it; vm.prefs["claude"] = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("مفتاح Claude API") }, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(value = gemini, onValueChange = { gemini = it; vm.prefs["gemini"] = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("مفتاح Gemini API") }, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp))
                    TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "إخفاء الإعدادات المتقدمة" else "الإعدادات المتقدمة", color = Muted) }
                    if (advanced) {
                        listOf("claudeModel" to "نموذج Claude", "geminiModel" to "نموذج Gemini").forEach { (key, label) ->
                            var value by remember { mutableStateOf(vm.prefs[key]) }
                            OutlinedTextField(value, { value = it; vm.prefs[key] = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, shape = RoundedCornerShape(14.dp))
                        }
                    }
                }
            }
            Text("ملاحظة أمان: مفاتيح API تُشفّر محلياً باستخدام Android Keystore. لا تشارك مفاتيحك مع أي شخص.", color = Color(0xFFFFC078), fontSize = 11.sp)
        }
    }

    @Composable
    private fun CapabilityTile(symbol: String, title: String, detail: String, modifier: Modifier = Modifier) {
        Column(
            modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF211719)).padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(symbol, color = Color(0xFFFF806B), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
        }
    }

    @Composable
    private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) =
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 13.sp)
            Switch(checked = on, onCheckedChange = change)
        }
}
