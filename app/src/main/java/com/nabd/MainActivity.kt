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
        val working = s.phase == Phase.WORKING || s.phase == Phase.LISTENING

        // Skydive-inspired mobile workspace: one live stage, one command bar, visible activity.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("مساحة نبض", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("قل له ما تريد… وشاهد التنفيذ", color = Muted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (working) {
                    OutlinedButton(onClick = { vm.stop() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), border = BorderStroke(1.dp, Color(0xFF85413D)), shape = RoundedCornerShape(50)) {
                        Text("إيقاف", color = Color(0xFFFF8B80), fontSize = 11.sp)
                    }
                }
                Surface(color = if (working) Color(0xFF153A2B) else Color(0xFF24262B), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (working) Color(0xFF54D99A) else Color(0xFF8D929B)))
                        Text(if (working) "يعمل الآن" else "جاهز", fontSize = 11.sp, color = Color.White)
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101216)), shape = RoundedCornerShape(28.dp), border = BorderStroke(1.dp, Color(0xFF292D34))) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("جلسة مباشرة", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("NABD  /  LIVE", color = Color(0xFF8D929B), fontSize = 9.sp, letterSpacing = 1.2.sp)
                }
                Box(Modifier.fillMaxWidth().height(238.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF090B0F)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LiveOrb(Modifier.size(112.dp))
                        Text(if (working) s.phase.label else "أنا جاهز يا زيد", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(if (working) s.note else "اكتب أمرك أو احكيه بصوتك", color = Muted, fontSize = 11.sp)
                    }
                    Surface(Modifier.align(Alignment.TopStart).padding(10.dp), color = Color(0xFF1C2027), shape = RoundedCornerShape(8.dp)) {
                        Text("●  ${if (working) "تنفيذ" else "بانتظار الأمر"}", modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp), fontSize = 9.sp, color = if (working) Color(0xFF73E0AA) else Muted)
                    }
                    Text("نبض", Modifier.align(Alignment.BottomEnd).padding(12.dp), color = Color(0xFF555B66), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.weight(1f), color = Color(0xFF191D23), shape = RoundedCornerShape(13.dp)) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("العقل", color = Color(0xFF8F98A7), fontSize = 10.sp)
                            Text(s.link, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    Surface(Modifier.weight(1f), color = Color(0xFF191D23), shape = RoundedCornerShape(13.dp)) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("الحالة", color = Color(0xFF8F98A7), fontSize = 10.sp)
                            Text(s.phase.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }

        Text("ماذا تريد من نبض؟", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF15181E)), shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, Color(0xFF30343D))) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("مثلاً: افتح CapCut وسوّي فيديو…", color = Color(0xFF737B88), fontSize = 13.sp) },
                    shape = RoundedCornerShape(15.dp), minLines = 2, maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) { vm.run(text.trim()); text = "" } }),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFF8C929D), unfocusedBorderColor = Color(0xFF343943), focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { if (text.isNotBlank()) { vm.run(text.trim()); text = "" } }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE7E9ED), contentColor = Color(0xFF101216))) {
                        Text("ابدأ التنفيذ  ↗", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { listen() }, modifier = Modifier.size(48.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Color(0xFF454B56)), contentPadding = PaddingValues(0.dp)) {
                        Text("🎙", fontSize = 18.sp)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("افتح يوتيوب", "شغّل فيروز", "ابحث عن…").forEach { example ->
                SuggestionChip(onClick = { vm.run(example) }, label = { Text(example, fontSize = 10.sp, color = Color.White) }, colors = SuggestionChipDefaults.suggestionChipColors(containerColor = Color(0xFF171A20)), border = BorderStroke(1.dp, Color(0xFF2C313A)))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("سجل التنفيذ", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("${history.size} مهام", color = Muted, fontSize = 10.sp)
        }
        if (history.isEmpty()) {
            Text("ستظهر هنا الأوامر والنتائج التي ينفذها نبض.", color = Muted, fontSize = 11.sp)
        } else {
            history.takeLast(5).reversed().forEach { turn ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14171C)), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Color(0xFF272C34))) {
                    Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF292E37)), contentAlignment = Alignment.Center) { Text("↗", color = Color.White, fontSize = 14.sp) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(turn.said, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(turn.reply, color = Muted, fontSize = 11.sp)
                            Text("${turn.source}  ·  ${"%.1f".format(turn.millis / 1000f)} ث", color = Color(0xFF707784), fontSize = 9.sp)
                        }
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
