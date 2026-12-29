package com.alpha.assistant.ui

import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiModels
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.KeyCheck
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.StringRes
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.LegacyKeys
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.ScreenContext
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.diagnostics.UiFailureDiagnostics
import com.alpha.assistant.images.ImageProvider
import com.alpha.assistant.images.imageProviders
import com.alpha.assistant.surfaces.ASSIST_INVOCATION
import com.alpha.assistant.surfaces.AlphaTileService
import com.alpha.assistant.surfaces.AssistantCapture
import com.alpha.assistant.tools.agentReply
import com.alpha.assistant.voice.LiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveTiming
import com.alpha.assistant.voice.LiveTransport
import com.alpha.assistant.voice.LiveVoiceSession
import com.alpha.assistant.voice.VoiceSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal typealias VoiceFactory = (Application, CoroutineScope, (String) -> Unit) -> VoiceSession

/** A chat decision of the agent without search. */
internal fun chatDecision(kind: String, text: String, brief: String = "") =
    JSONObject().put("kind", kind).put("text", text).put("brief", brief).put("search", "none").toString()

/** The mini-app that [FixtureProvider] generates. */
internal const val FIXTURE_APP = """{"formatVersion":3,"title":"Fixture","description":"","capabilities":[],"stateSchema":{"count":"number"},"initialState":{"count":0},"ui":{"type":"text","text":"Count","bind":"count"},"source":"return {state:input.state};"}"""

/** The reply of a template call of a scripted provider whose script has no template reply: the screen goes on with its plan call. */
internal const val NO_TEMPLATE = "outside(\"other\")"

/** Answers a template call ([CloudGenerationStage.APP_FILE_TEMPLATE]) with [NO_TEMPLATE] and gives true. Each other request gives false. */
internal suspend fun answerNoTemplate(request: CloudRequest, emit: suspend (CloudEvent) -> Unit): Boolean {
    if (request.generationStage != CloudGenerationStage.APP_FILE_TEMPLATE) return false
    emit(CloudEvent.Text(NO_TEMPLATE))
    emit(CloudEvent.RoundComplete(NO_TEMPLATE, false))
    return true
}

/** A template call gets [NO_TEMPLATE] before the count, so [calls] counts no template call. */
internal class FixtureProvider(private val reply: String = "Fixture response") : ChatProvider {
    @Volatile var calls = 0
    @Volatile var lastRequest: CloudRequest? = null
    var automationDraft: String? = null
    @Volatile var memoryFact: String? = null
    var devicePlanSteps: List<com.alpha.assistant.agent.PhoneActionEvidence>? = null
    var agentProposal: String? = null
    @Volatile var failure: Exception? = null              // thrown after the count
    @Volatile var gate: CompletableDeferred<Unit>? = null // awaited before the answer
    @Volatile var courseTopic: String? = null
    /** The chat decision creates the fixture app, so the request goes through the mini-app generation. */
    @Volatile var createApp = false
    /** The follow calls of voice-only turns (plan "one scene", decision 19). [calls] does not count them. */
    val follows = java.util.concurrent.CopyOnWriteArrayList<CloudRequest>()
    /** The decision of each follow call, after [followGate]. */
    @Volatile var follow = CloudEvent.Follow("none", "", "")
    @Volatile var followGate: CompletableDeferred<Unit>? = null
    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        if (request.follow) {
            follows += request
            followGate?.await()
            emit(follow)
            return
        }
        if (answerNoTemplate(request, emit)) return
        synchronized(this) { calls++; lastRequest = request }
        failure?.let { throw it }
        gate?.await()
        courseTopic?.takeIf { request.chatDecision }?.let {
            emit(CloudEvent.RoundComplete("", false, com.alpha.assistant.data.MessageProvenance.CLEAN, courseTopic = it))
            return
        }
        automationDraft?.let { arguments ->
            val definition = com.alpha.assistant.automations.AutomationDraftTool.bind(arguments, checkNotNull(request.automationDraftChatId))
            emit(CloudEvent.RoundComplete("", false, com.alpha.assistant.data.MessageProvenance.CLEAN, automationDraft = definition.json))
            return
        }
        memoryFact?.takeIf { request.chatDecision }?.let {
            emit(CloudEvent.RoundComplete("", false, com.alpha.assistant.data.MessageProvenance.CLEAN, memoryFact = it))
            return
        }
        devicePlanSteps?.takeIf { request.chatDecision && request.allowDevicePlan }?.let {
            emit(CloudEvent.RoundComplete("", false, com.alpha.assistant.data.MessageProvenance.CLEAN, devicePlanSteps = it))
            return
        }
        agentProposal?.takeIf { request.agentPlan }?.let {
            emit(CloudEvent.RoundComplete(it, false))
            return
        }
        if (request.generationStage == CloudGenerationStage.AGENT) {
            emit(CloudEvent.Text(request.agentReply(FIXTURE_APP)))
            return
        }
        if (request.generationStage != null) {
            emit(CloudEvent.Text(FIXTURE_APP))
            return
        }
        val decision = if (createApp) chatDecision("create", reply, "Make a counter") else chatDecision("answer", reply)
        emit(CloudEvent.RoundComplete(decision, false))
    }
}

// A fixture opts into an open chat without writing navigation state to SQLite.
private val seededChats = java.util.WeakHashMap<ShellStore, String>()

internal fun ShellStore.seedOpenChat(id: String?) {
    synchronized(seededChats) {
        if (id == null) seededChats.remove(this) else seededChats[this] = id
    }
}

internal fun ShellViewModel.openSeededChat(store: ShellStore): ShellViewModel = apply {
    synchronized(seededChats) { seededChats[store] }?.let(::restoreTaskChat)
}

/** Old key stores that the app never uses. No test writes them, so a test model outside [ShellFixture] never reaches a real old key (decision 10). */
internal fun isolatedLegacyKeys(context: Context): LegacyKeys =
    LegacyKeys(context, "test-legacy-deepseek", "alpha.test.shell.legacy.deepseek", "test-legacy-images", "alpha.test.shell.legacy.images")

/** Model choices that the app never uses, so a test model outside [ShellFixture] never changes the real «Модели» choices. */
internal fun isolatedModels(context: Context): AiModels = AiModels(context, "test-ai-models")

/** A fake DeepSeek key ("sk-" and 32 hex digits). It is built at run time, so no source line holds a key-shaped literal that secret scanning blocks. */
internal fun fakeDeepSeekKey(half: String = "0123456789abcdef"): String = "sk-$half$half"

/** A capture as `AlphaVoiceSession` begins it, with a 32 px screenshot when [withImage]. A null [screen] is a capture before `onHandleAssist`. */
internal fun beginCapture(screen: ScreenContext?, withImage: Boolean = true): String {
    lateinit var id: String
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        id = AssistantCapture.begin()
        screen?.let { AssistantCapture.updateScreen(id, it) }
        if (withImage) AssistantCapture.updateScreenshot(id, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) })
    }
    return id
}

/** The assistant sheet of [invocation], as `AlphaVoiceSession` opens it. A test starts it from the app context, so in a new task. */
internal fun assistIntent(context: Context, invocation: String?): Intent =
    AlphaTileService.entryIntent(context).putExtra(ASSIST_INVOCATION, invocation)

/** An image settings file that the app never uses, for a test model outside [ShellFixture]. */
internal const val ISOLATED_IMAGES = "test-images"

/**
 * A voice settings file that the app never uses, for a test model or session outside [ShellFixture]. It keeps GPT-Live as the engine, so the
 * listening for the name, which the engine on the phone turns on, stays off in a test that does not test the voice.
 */
internal val ISOLATED_VOICE: String get() = "test-voice".also {
    com.alpha.assistant.voice.VoiceSettings(InstrumentationRegistry.getInstrumentation().targetContext, it).engine =
        com.alpha.assistant.voice.VoiceEngineKind.GPT_LIVE
}

/**
 * An isolated shell database, key, and provider for one test. Its voice file keeps GPT-Live as the engine, as the tests of the GPT-Live voice
 * mode expect, and so the listening for the name stays off. [freshVoice] keeps the voice file empty, as on a new install.
 */
internal class ShellFixture(prefix: String, freshVoice: Boolean = false) {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    val name: String = "$prefix-${UUID.randomUUID()}"
    val store: ShellStore = ShellStore(context, "$name.db")
    val keys: SecureKeyStore = SecureKeyStore(context, name, name)
    /** The Exa key store of the test (spec 7.7). It starts empty, so no screen of a test searches the web for photos. */
    val exa: SecureKeyStore = SecureKeyStore(context, "$name-exa", "$name-exa")
    /** The Exa key check of the settings. A device test never calls the real Exa. */
    @Volatile var exaCheck: suspend (String) -> KeyCheck = { KeyCheck.ACCEPTED }
    /** The Typesafe key store of the test (split voice design, E11). It starts empty. */
    val typesafe: SecureKeyStore = SecureKeyStore(context, "$name-typesafe", "$name-typesafe")
    /** The ElevenLabs key store of the test. It starts empty, so no test sends a text to the voice of the cloud. */
    val eleven = SecureKeyStore(context, "$name-eleven", "$name-eleven")
    /** The access key of the Content Store of the test. It starts empty. */
    val storeKeys = SecureKeyStore(context, "$name-store-key", "$name-store-key")
    /** The Typesafe key check of the settings. A device test never calls the real Typesafe. */
    @Volatile var typesafeCheck: suspend (String) -> KeyCheck = { KeyCheck.ACCEPTED }
    /** The download of one web photo of the photo card, read when the activity starts. Null keeps the network download of a paid check. */
    @Volatile var photoOpen: (suspend (String) -> okhttp3.Response?)? = null
    // The old stores get their own names and aliases, so no test touches the production stores or the account store.
    private val legacyDeepSeek = "$name-legacy-deepseek"
    private val legacyImages = "$name-legacy-images"
    val legacy: LegacyKeys = LegacyKeys(context, legacyDeepSeek, legacyDeepSeek, legacyImages, legacyImages)
    val provider: FixtureProvider = FixtureProvider()
    val models: AiModels = AiModels(context, "$name-models")
    /** The image settings file of the model. The model never uses the app file. */
    val imageStore: String = "$name-images"
    /** The voice settings file of the model and of a test session. Neither uses the app file. */
    val voiceStore: String = "$name-voice"
    init { if (!freshVoice) com.alpha.assistant.voice.VoiceSettings(context, voiceStore).engine = com.alpha.assistant.voice.VoiceEngineKind.GPT_LIVE }
    @Volatile var model: ShellViewModel? = null
    /** The key check of «Согласиться и сохранить». A device test never calls a real provider. */
    @Volatile var keyCheck: suspend (AiAccount) -> KeyCheck = { KeyCheck.ACCEPTED }

    /** A voice mode with a scripted [socket] and [audio] on a loopback endpoint, so no test reaches OpenAI. */
    fun liveVoice(socket: FakeLiveTransport, audio: LiveAudio, timing: LiveTiming = LiveTiming()): LiveVoiceFactory =
        liveVoice(socket, audio, Endpoints { "http://127.0.0.1:4000" }, timing)

    /** A voice mode with any [transport] on [endpoints], such as a scripted server or a real socket of a paid check. */
    fun liveVoice(transport: LiveTransport, audio: LiveAudio, endpoints: Endpoints, timing: LiveTiming = LiveTiming()): LiveVoiceFactory {
        // An earlier test of the same process can turn the classifier off for the app run (K8) or turn free moves off.
        LiveVoiceBridge.classifierOffForApp = false
        LiveVoiceBridge.FREE_ANSWER_MOVES = true
        return { app, scope -> LiveVoiceSession(app, scope, transport, { audio }, { keys.account().getOrNull() }, endpoints, timing) }
    }

    /** A loopback test passes a [chat] provider that reads [models], and [imageProviders] with no network. */
    fun install(saveKey: Boolean = true, voice: VoiceFactory? = null, onboarding: Boolean = false, chat: ChatProvider = provider,
        liveVoice: LiveVoiceFactory? = null, imageProviders: Map<String, ImageProvider> = imageProviders(Endpoints.PRODUCTION),
        phoneVoice: PhoneVoiceSetup? = null, microphone: com.alpha.assistant.voice.PcmSource = com.alpha.assistant.voice.Microphone,
        weatherLocator: com.alpha.assistant.weather.WeatherLocator? = null) {
        if (saveKey) check(keys.save("alpha-test-only", AiProvider.OPENAI).isSuccess)
        CloudTestActivity.factory = { app ->
            ShellViewModel(app, chat, store, keys, voiceFactory = voice, liveVoiceFactory = liveVoice, offerOnboarding = onboarding, keyCheck = { keyCheck(it) }, legacy = legacy, models = models, imageStore = imageStore, voiceStore = voiceStore,
                imageProviders = imageProviders, exaKeys = exa, exaCheck = { exaCheck(it) }, photoOpen = photoOpen,
                typesafeKeys = typesafe, typesafeCheck = { typesafeCheck(it) }, elevenKeys = eleven, storeKeys = storeKeys, phoneVoice = phoneVoice,
                microphone = microphone, weatherLocator = weatherLocator ?: com.alpha.assistant.weather.AndroidWeatherLocator(app))
                .openSeededChat(store).also { model = it }
        }
    }
    fun seedLegacyDeepSeek(key: String = "sk-" + "0123456789abcdef".repeat(2)) =
        check(SecureKeyStore(context, legacyDeepSeek, legacyDeepSeek).save(key, AiProvider.DEEPSEEK).isSuccess)
    fun seedLegacyOpenRouter(key: String = "sk-or-v1-legacy") =
        check(SecureKeyStore(context, legacyImages, legacyImages).save(key, AiProvider.OPENROUTER).isSuccess)
    /** An old DeepSeek store that reports a key but does not decrypt: the ciphertext has no IV. */
    fun seedUnreadableLegacyDeepSeek() =
        check(context.getSharedPreferences(legacyDeepSeek, Context.MODE_PRIVATE).edit().putString("ciphertext", "AAAA").commit())
    fun seedChat(id: String, title: String, message: String, selected: Boolean = false, updatedAt: Long = 1L) {
        store.saveConversation(Conversation(id, title, updatedAt, updatedAt, messages = listOf(Message("$id-u", "user", message, updatedAt, "sent"))))
        if (selected) store.seedOpenChat(id)
    }
    fun launch(): ActivityScenario<CloudTestActivity> = ActivityScenario.launch(CloudTestActivity::class.java)
    fun remove() {
        CloudTestActivity.factory = null
        SystemClock.sleep(150)
        // Every step runs, even when an earlier one throws. The first failure is reported after all steps.
        val steps = listOf<() -> Unit>(
            // The tool controller can still open its database in the background: deleting the file under that open locks the next test (stage 5, V5).
            { model?.let { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(10_000) { it.tools.closeAndJoin() } } } },
            { store.close() },
            { context.deleteDatabase("$name.db"); context.deleteDatabase("$name.db-tools.db"); context.deleteDatabase("$name.db-tools.db-automations.db") },
            { keys.clear() },
            { exa.clear(); context.deleteSharedPreferences("$name-exa") },
            { typesafe.clear(); context.deleteSharedPreferences("$name-typesafe") },
            { eleven.clear(); context.deleteSharedPreferences("$name-eleven") },
            { storeKeys.clear(); context.deleteSharedPreferences("$name-store-key") },
            { context.deleteSharedPreferences(name); context.deleteSharedPreferences("$name-models"); context.deleteSharedPreferences(imageStore); context.deleteSharedPreferences(voiceStore) },
            { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(name); deleteEntry("$name-exa"); deleteEntry("$name-typesafe"); deleteEntry("$name-eleven"); deleteEntry("$name-store-key") } },
            // The clear methods also delete the Keystore aliases.
            { legacy.clear(AiProvider.DEEPSEEK); legacy.clear(AiProvider.OPENROUTER) },
            { context.deleteSharedPreferences(legacyDeepSeek); context.deleteSharedPreferences(legacyImages) },
            { removeShellIndexes(context, "$name.db") },
            { com.alpha.assistant.tools.photoDir(context, "$name.db-tools.db").deleteRecursively() },
        )
        steps.mapNotNull { step -> runCatching(step).exceptionOrNull() }.firstOrNull()?.let { throw it }
    }
}

/** Sends Back events to a dispatcher, as the system Back input does. Call it on the main thread. */
internal class TestBackInput : NavigationEventInput() {
    fun start(event: NavigationEvent) = dispatchOnBackStarted(event)
    fun progress(event: NavigationEvent) = dispatchOnBackProgressed(event)
    fun complete() = dispatchOnBackCompleted()
}

/** Black-box UiAutomation helpers. On API 34 and later, each lookup reads a fresh tree, so a poll never reads stale cached nodes. */
internal class ShellRobot(fixture: String) {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation: UiAutomation = instrumentation.uiAutomation
    val diagnostics: UiFailureDiagnostics = UiFailureDiagnostics(fixture)

    /**
     * Runs [block] with the name of each theme, first "light" and then "dark", with the device in that theme. [themes] names the themes to
     * run, or null for both. At the end the device has its theme of before again (the look tests).
     */
    fun inEachTheme(themes: Collection<String>? = null, block: (String) -> Unit) {
        val night = checkNotNull(Regex("""Night mode: (\S+)""").find(shell("cmd uimode night"))).groupValues[1]
        try {
            for ((theme, mode) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES).filter { themes == null || it.first in themes }) {
                shell("cmd uimode night ${if (mode == Configuration.UI_MODE_NIGHT_YES) "yes" else "no"}")
                waitUntil { (android.content.res.Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == mode }
                block(theme)
            }
        } finally { shell("cmd uimode night $night") }
    }

    /**
     * Saves the screen in dark theme to [target] (a live probe). The activity recreates on each theme change, so the call waits for the frames
     * of the dark screen, and then for the theme of before again.
     */
    fun saveDarkScreen(target: java.io.File) {
        inEachTheme(listOf("dark")) { awaitFrames(40); saveScreen(target) }
        waitUntil { (android.content.res.Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES }
        awaitFrames(40)
    }

    /** The text of the test asset [path]. */
    fun testAsset(path: String): String = instrumentation.context.assets.open(path).bufferedReader().use { it.readText() }

    /** The template files of [folder] in the external files directory of the app, which adb puts there, in the order of their names. */
    fun pushedPlans(folder: String): List<java.io.File> =
        java.io.File(instrumentation.targetContext.getExternalFilesDir(null), folder).listFiles { file -> file.name.endsWith(".plan") }?.sortedBy { it.name }.orEmpty()

    /**
     * The pictures of a look test: [block] runs in each theme (inEachTheme, [themes]) with a function that gives the file of a name,
     * look/<name>-<theme>-<size>.png in the external files directory of the app, with -<tag> after the size when [tag] is set. size is phone
     * below 600 dp of the smallest width, else fold.
     */
    fun lookPictures(tag: String? = null, themes: Collection<String>? = null, block: (theme: String, file: (String) -> java.io.File) -> Unit) {
        val context = instrumentation.targetContext
        val out = java.io.File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val size = if (context.resources.configuration.smallestScreenWidthDp < 600) "phone" else "fold"
        inEachTheme(themes) { theme -> block(theme) { name -> java.io.File(out, "$name-$theme-$size${tag?.let { "-$it" }.orEmpty()}.png") } }
    }

    /** Only for synthetic journeys. Optional pauses make the screen recordings legible. */
    fun captureStep(name: String) {
        automation.waitForIdle(300, 3_000)
        awaitFrames(12)
        val out = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "resonance").apply { mkdirs() }
        saveScreen(java.io.File(out, "$name.png"))
        if (InstrumentationRegistry.getArguments().getString("showSteps") == "true") SystemClock.sleep(1_200)
    }

    /** The screen as a PNG picture in [target], for the look sheets (StageDataLookTest, StageLibraryLookTest, StageStyleLookTest). */
    fun saveScreen(target: java.io.File) {
        val picture = checkNotNull(if (SyntheticWindow.restricted) SyntheticWindow.capture() else automation.takeScreenshot())
        try {
            target.outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { picture.recycle() }
        println("look ${target.name}")
    }

    // Without arguments, the text is not formatted, as stringResource(id) does.
    /** Gives app strings only. A test reads a library label from the activity resources. */
    fun text(@StringRes id: Int, vararg args: Any): String =
        if (args.isEmpty()) instrumentation.targetContext.getString(id) else instrumentation.targetContext.getString(id, *args)
    fun find(label: String): AccessibilityNodeInfo? = find(diagnostics.freshRoot(), label)
    /** The text and contentDescription values of all nodes in the active window. A node outside a scroll viewport can be absent. */
    fun texts(): List<String> = texts(diagnostics.freshRoot())
    fun waitFor(label: String): AccessibilityNodeInfo {
        diagnostics.target(label)
        var result: AccessibilityNodeInfo? = null
        waitUntil { result = find(label); result != null }
        return result!!
    }
    // A null root or another app's window is not proof that the label left the app.
    fun waitGone(label: String) {
        diagnostics.target(label)
        waitUntil {
            val root = diagnostics.freshRoot()
            root?.packageName?.toString() == instrumentation.targetContext.packageName && find(root, label) == null
        }
    }
    fun waitUntil(condition: () -> Boolean) = waitUntil(10_000, condition)
    fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        diagnostics.capture("wait-timeout")
        fail("UI condition did not complete within ${timeoutMs / 1000} seconds")
    }
    /** Waits for a field that shows [label] as its value, such as the choice of a read-only menu field. A text or a link with the same words does not count. */
    fun selected(label: String): AccessibilityNodeInfo {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.className?.toString() == "android.widget.EditText" && node.text?.toString() == label) return node
            repeat(node.childCount) { search(childOrNull(node, it))?.let { match -> return match } }
            return null
        }
        diagnostics.target(label)
        var result: AccessibilityNodeInfo? = null
        waitUntil { result = search(diagnostics.freshRoot()); result != null }
        return result!!
    }
    // Compose UI 1.12.1 marks only an enabled field as editable, so a field that is disabled for a short time needs a wait.
    // The climb stops at the first ancestor that holds a field and takes the first field in it.
    fun field(label: String): AccessibilityNodeInfo {
        fun textField(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.className?.toString() == "android.widget.EditText") return node
            repeat(node.childCount) { node.getChild(it)?.let { child -> textField(child)?.let { return it } } }
            return null
        }
        diagnostics.target(label)
        var result: AccessibilityNodeInfo? = null
        waitUntil {
            var node = find(label)
            var nearest: AccessibilityNodeInfo? = null
            while (node != null && nearest == null) {
                nearest = textField(node)
                node = node.parent
            }
            result = nearest?.takeIf { it.isEditable }
            result != null
        }
        return result!!
    }
    fun click(label: String) {
        diagnostics.target(label)
        var node: AccessibilityNodeInfo? = null
        waitUntil {
            node = generateSequence(find(label)) { it.parent }.firstOrNull { it.isClickable }
            node?.let { it.isVisibleToUser && it.isEnabled && AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK in it.actionList } == true
        }
        assertTrue(diagnostics.click(label,node))
        automation.waitForIdle(100, 3000)
    }
    fun cameraEvidence(name: String, facing: Int? = null) {
        val context = instrumentation.targetContext
        val directory = java.io.File(checkNotNull(context.getExternalFilesDir(null)), "camera-facing-qa")
        check(directory.isDirectory || directory.mkdirs())
        if (facing != null) {
            val manager = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
            val facingKey = android.hardware.camera2.CameraCharacteristics.LENS_FACING
            var actual: Pair<String, Int?>? = null
            waitUntil {
                val clients = shell("dumpsys media.camera").substringAfter("Active Camera Clients:")
                    .substringBefore("Allowed user IDs:")
                val id = Regex("Camera ID: ([^,]+),[^\\n]*Client Package Name: com.alpha.assistant")
                    .find(clients)?.groupValues?.get(1)
                actual = id?.let { it to manager.getCameraCharacteristics(it).get(facingKey) }
                actual?.second == facing
            }
            java.io.File(directory, "$name.txt").writeText("Camera ID and lens facing = $actual\n")
        }
        val screenshot = checkNotNull(automation.takeScreenshot())
        try {
            java.io.File(directory, "$name.png").outputStream().use {
                check(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }

    fun back() {
        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        automation.waitForIdle(100, 3000)
    }
    fun secure(scenario: ActivityScenario<*>): Boolean {
        var flags = 0
        scenario.onActivity { flags = it.window.attributes.flags }
        return (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    }
    // The scrim gets its label only after the drawer settles open, and loses it only after the drawer settles closed.
    fun openDrawer(scenario: ActivityScenario<*>) {
        click(text(R.string.menu))
        awaitDrawerOpen(scenario)
    }
    /** The consent text of the key page. It names the page with the access to Memory. */
    fun consent(provider: String): String = text(R.string.consent_text, provider, text(R.string.access_title))
    /** Opens a page of Settings from the menu. */
    fun openSettings(scenario: ActivityScenario<*>, @StringRes section: Int) {
        openDrawer(scenario)
        click(text(R.string.settings))
        awaitDrawerClosed(scenario)
        reveal(text(section))
        click(text(section))
    }
    /** Opens «Доступ ИИ к памяти» with one tap on the status line of Memory. */
    fun openAccess() {
        click(text(R.string.res_memory))
        tapAction(text(R.string.access_title))
        toggle(text(R.string.access_title))
    }
    /** Taps the control that names its action [label] to a screen reader. */
    fun tapAction(label: String) {
        // The status line of Memory changes while the page loads, so a node can leave between the search and the tap.
        waitUntil {
            first(diagnostics.freshRoot()) { it.isEnabled && it.actionList.any { action ->
                action.id == AccessibilityNodeInfo.ACTION_CLICK && action.label?.toString() == label } }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        automation.waitForIdle(100, 3000)
    }
    /** The row of [label] with a switch, a check, or a radio button. The title of a page can have the same words. */
    fun toggle(label: String): AccessibilityNodeInfo {
        var node: AccessibilityNodeInfo? = null
        waitUntil { node = first(diagnostics.freshRoot()) { it.isCheckable && label in texts(it).map(String::trimEnd) }; node != null }
        return node!!
    }
    /** Taps the row of [label] and waits until it shows [on]. */
    fun switch(label: String, on: Boolean) {
        reveal(label, forward = null)
        waitUntil { toggle(label).isEnabled }
        assertTrue(diagnostics.click(label, toggle(label)))
        waitUntil { toggle(label).isChecked == on }
    }
    fun awaitDrawerOpen(scenario: ActivityScenario<*>) = waitFor(closeDrawerLabel(scenario))
    fun awaitDrawerClosed(scenario: ActivityScenario<*>) = waitGone(closeDrawerLabel(scenario))
    /** The top of the keyboard in screen pixels, or null while the keyboard is hidden. */
    fun keyboardTop(scenario: ActivityScenario<*>): Int? {
        var top: Int? = null
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
                val origin = IntArray(2).also { decor.getLocationOnScreen(it) }
                top = origin[1] + decor.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            }
        }
        return top
    }
    /**
     * Hides the keyboard through the insets controller and waits until it is hidden. A back is not safe for this step: when the app
     * hides the keyboard by itself, as after an enter action that finishes a field, the back can arrive after that hide and close the activity.
     */
    fun hideKeyboard(scenario: ActivityScenario<*>) {
        scenario.onActivity { WindowCompat.getInsetsController(it.window, it.window.decorView).hide(WindowInsetsCompat.Type.ime()) }
        waitUntil { keyboardTop(scenario) == null }
        // Android reports the closed keyboard one or two frames before the app draws it. Until then the keyboard is at its full height, and Back is for it.
        awaitFrames(6)
    }
    /**
     * In landscape, [focus] raises the keyboard. Then each of [labels] must be a full target that ends at or above the keyboard top.
     * The keyboard and the portrait orientation are restored after the check.
     */
    fun assertAboveLandscapeKeyboard(scenario: ActivityScenario<*>, labels: List<String>, focus: () -> Unit) {
        try {
            rotate(scenario, landscape = true)
            focus()
            // The keyboard inset animates, so the check waits until the keyboard top and the bounds stay the same for 500 ms.
            var last = ""
            var since = SystemClock.uptimeMillis()
            waitUntil {
                val sample = "${keyboardTop(scenario)} " + labels.map { label -> find(label)?.let { node -> Rect().also { node.getBoundsInScreen(it) } } }
                if (sample != last) { last = sample; since = SystemClock.uptimeMillis() }
                keyboardTop(scenario) != null && SystemClock.uptimeMillis() - since >= 500
            }
            val keyboardTop = checkNotNull(keyboardTop(scenario))
            for (label in labels) {
                val bounds = assertTarget(label)
                assertTrue("$label $bounds ends at or above the keyboard top $keyboardTop", bounds.bottom <= keyboardTop)
            }
        } finally {
            scenario.onActivity { WindowCompat.getInsetsController(it.window, it.window.decorView).hide(WindowInsetsCompat.Type.ime()) }
            rotate(scenario, landscape = false)
        }
    }
    /** Returns the screen bounds of the checked clickable node. */
    fun assertTarget(label: String): Rect {
        var node: AccessibilityNodeInfo? = waitFor(label)
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull("No clickable node for $label", node)
        val bounds = Rect().also { node!!.getBoundsInScreen(it) }
        // The safe area is the window without the system bars and the display cutout, as ShellWorkflowTest bounds the status bar.
        val safe = Rect()
        instrumentation.runOnMainSync {
            val decor = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single().window.decorView
            val origin = IntArray(2).also { decor.getLocationOnScreen(it) }
            val insets = checkNotNull(ViewCompat.getRootWindowInsets(decor))
                .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            safe.set(origin[0] + insets.left, origin[1] + insets.top, origin[0] + decor.width - insets.right, origin[1] + decor.height - insets.bottom)
        }
        val minSize = (48 * instrumentation.targetContext.resources.displayMetrics.density).toInt()
        assertTrue("Target is visible: $label", node!!.isVisibleToUser)
        assertTrue("Target $bounds is inside the safe area $safe: $label", safe.contains(bounds))
        assertTrue("48dp touch target $bounds: $label", bounds.width() >= minSize && bounds.height() >= minSize)
        return bounds
    }
    /** Waits until [assertTarget] passes without a scroll by the test, for a target that the app scrolls into view. */
    fun awaitTarget(label: String) = waitUntil { runCatching { assertTarget(label) }.isSuccess }
    fun bounds(label: String): Rect = Rect().also { waitFor(label).getBoundsInScreen(it) }

    fun assertScreenshotShows(label: String) {
        diagnostics.target(label)
        waitUntil {
            val node = find(label)?.takeIf { it.isVisibleToUser } ?: return@waitUntil false
            val region = Rect().also(node::getBoundsInScreen)
            val image = checkNotNull(automation.takeScreenshot())
            try {
                if (region.isEmpty || !Rect(0, 0, image.width, image.height).contains(region)) return@waitUntil false
                val pixels = IntArray(region.width() * region.height())
                image.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
                pixels.any { it != pixels[0] }
            } finally {
                image.recycle()
            }
        }
    }
    fun rotate(scenario: ActivityScenario<*>, landscape: Boolean) {
        scenario.onActivity { it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        waitUntil {
            var orientation = Configuration.ORIENTATION_UNDEFINED
            scenario.onActivity { orientation = it.resources.configuration.orientation }
            val root = Rect().also { diagnostics.freshRoot()?.getBoundsInScreen(it) }
            orientation == expected && if (landscape) root.width() > root.height() else root.height() > root.width()
        }
    }
    /** Runs [block] with a test Back input on the activity dispatcher, and removes the input after the block. */
    fun <T> withBackInput(scenario: ActivityScenario<*>, block: (TestBackInput) -> T): T {
        val input = TestBackInput()
        scenario.onActivity { (it as NavigationEventDispatcherOwner).navigationEventDispatcher.addInput(input) }
        try { return block(input) } finally { scenario.onActivity { (it as NavigationEventDispatcherOwner).navigationEventDispatcher.removeInput(input) } }
    }
    /** Waits for [count] Choreographer frames. A frame count is a condition, not a fixed sleep. */
    fun awaitFrames(count: Int) {
        val frames = CountDownLatch(count)
        instrumentation.runOnMainSync {
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    frames.countDown()
                    if (frames.count > 0) Choreographer.getInstance().postFrameCallback(this)
                }
            })
        }
        assertTrue("$count frames did not pass within 10 seconds", frames.await(10, TimeUnit.SECONDS))
    }
    /** The visible right edge of the modal drawer. Read on the main thread. */
    fun drawerRight(activity: Activity): Float {
        val title = activity.getString(androidx.compose.ui.R.string.navigation_menu)
        return nodes(activity).firstOrNull { node ->
            node.config.getOrNull(SemanticsProperties.PaneTitle) == title && node.boundsInRoot.width > 0f
        }?.boundsInRoot?.right ?: 0f
    }
    /** Main thread only. The scrim has its label only while the drawer is settled open. */
    fun scrimLabeled(activity: Activity): Boolean = activity.getString(androidx.compose.ui.R.string.close_drawer).let { label ->
        nodes(activity).any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
    }
    /** [composed] and [composedText] read the composed nodes, also the nodes that a covering NavDisplay entry hides from accessibility. */
    fun composed(scenario: ActivityScenario<*>, tag: String): Boolean = composedNode(scenario) { it.getOrNull(SemanticsProperties.TestTag) == tag }
    fun composedText(scenario: ActivityScenario<*>, text: String): Boolean = composedNode(scenario, hasText(text))
    fun composedLink(scenario: ActivityScenario<*>, label: String, url: String): Boolean =
        composedNode(scenario) { config -> config.getOrNull(SemanticsProperties.Text)?.any { text ->
            text.getLinkAnnotations(0, text.length).any {
                (it.item as? androidx.compose.ui.text.LinkAnnotation.Url)?.url == url &&
                    text.text.substring(it.start, it.end) == label
            }
        } == true }
    /** Each composed text inside the node with [tag]: the text, its line count, and whether it overflows its bounds. */
    fun composedTextFit(scenario: ActivityScenario<*>, tag: String): List<Triple<String, Int, Boolean>> {
        val result = mutableListOf<Triple<String, Int, Boolean>>()
        scenario.onActivity { activity ->
            fun visit(node: SemanticsNode) {
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { read ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    if (read(layouts)) layouts.forEach { result += Triple(it.layoutInput.text.text, it.lineCount, it.hasVisualOverflow) }
                }
                node.children.forEach(::visit)
            }
            nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.forEach(::visit)
        }
        return result
    }
    /** True when a composed node inside the node with [tag], or that node itself, matches. */
    fun composedIn(scenario: ActivityScenario<*>, tag: String, match: (SemanticsConfiguration) -> Boolean): Boolean {
        var found = false
        scenario.onActivity { activity ->
            fun visit(node: SemanticsNode): Boolean = match(node.config) || node.children.any(::visit)
            found = nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.any(::visit)
        }
        return found
    }
    /** True when a composed text inside the node with [tag] is [text]. */
    fun composedTextIn(scenario: ActivityScenario<*>, tag: String, text: String): Boolean = composedIn(scenario, tag, hasText(text))
    /** A node whose text is [text]. */
    fun hasText(text: String): (SemanticsConfiguration) -> Boolean =
        { config -> config.getOrNull(SemanticsProperties.Text)?.any { it.text.trimEnd() == text } == true }
    /**
     * The window bounds of the first composed node inside the node with [tag] that matches, or null. The bounds come from the position
     * and the size of the node, so a scroll container or the strip does not clip them.
     */
    fun composedBoundsIn(scenario: ActivityScenario<*>, tag: String, match: (SemanticsConfiguration) -> Boolean): Rect? {
        var result: Rect? = null
        scenario.onActivity { activity ->
            fun find(node: SemanticsNode): SemanticsNode? = node.takeIf { match(it.config) } ?: node.children.firstNotNullOfOrNull(::find)
            val node = nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.firstNotNullOfOrNull(::find)
                ?: return@onActivity
            val at = node.positionInWindow
            result = Rect(at.x.roundToInt(), at.y.roundToInt(), (at.x + node.size.width).roundToInt(), (at.y + node.size.height).roundToInt())
        }
        return result
    }
    /** The window bounds of the composed node with [tag] and the width of its Compose root, in pixels. */
    fun composedBounds(scenario: ActivityScenario<*>, tag: String): Pair<Rect, Int> =
        checkNotNull(composedBoundsOrNull(scenario, tag)) { "Expected one composed node with tag $tag" }

    fun composedBoundsOrNull(scenario: ActivityScenario<*>, tag: String): Pair<Rect, Int>? {
        var result: Pair<Rect, Int>? = null
        scenario.onActivity { activity ->
            val node = nodes(activity).singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                ?: return@onActivity
            val bounds = node.boundsInWindow
            result = Rect(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt()) to
                node.layoutInfo.coordinates.findRootCoordinates().size.width
        }
        return result
    }
    // The OPPO device blocks shell grants, so the helper answers the permission dialog.
    fun allowMicrophone(scenario: ActivityScenario<*>) {
        fun granted() = instrumentation.targetContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted()) return
        scenario.onActivity { it.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 0) }
        fun allow(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.viewIdResourceName?.endsWith(":id/permission_allow_foreground_only_button") == true)
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            repeat(node.childCount) { if (allow(node.getChild(it))) return true }
            return false
        }
        waitUntil { allow(diagnostics.freshRoot()); granted() }
    }
    fun edit(label: String, value: String) {
        enter(label, value)
        waitUntil { field(label).text?.toString() == value }
    }
    // A password field shows dots, so this helper does not compare the text.
    fun enter(label: String, value: String) {
        assertTrue(field(label).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }))
        automation.waitForIdle(100, 3000)
    }
    /** Scrolls a visible container that supports the requested direction. */
    fun scrollForward(requireBoundsChange: Boolean = true): Boolean =
        scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, requireBoundsChange)

    fun scrollBackward(): Boolean = scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    private fun scroll(action: Int, requireBoundsChange: Boolean = true): Boolean {
        fun containers(node: AccessibilityNodeInfo?, path: List<Int> = emptyList()): Sequence<List<Int>> = sequence {
            if (node == null || !node.isVisibleToUser) return@sequence
            if (node.isScrollable && node.actionList.any { it.id == action }) yield(path)
            repeat(node.childCount) { yieldAll(containers(childOrNull(node, it), path + it)) }
        }
        fun current(path: List<Int>): AccessibilityNodeInfo? =
            path.fold(diagnostics.freshRoot()) { node, index -> node?.let { childOrNull(it, index) } }
        val paths = containers(diagnostics.freshRoot()).toList()
        for (path in paths) {
            val node = current(path) ?: continue
            val before = childBounds(node)
            if (node.performAction(action)) {
                awaitScrollEnd { current(path)?.let(::childBounds).orEmpty() }
                if (!requireBoundsChange || current(path)?.let(::childBounds) != before) return true
            }
        }
        return false
    }
    /** Scroll to [label]. A null direction permits searching both ways after a layout change. */
    fun reveal(label: String, forward: Boolean? = true): AccessibilityNodeInfo {
        diagnostics.target(label)
        var node = find(label)
        val directions = if (forward == null) listOf(true, false) else listOf(forward)
        // A page that opens now can take no scroll yet, so the search both ways goes on for the time of a wait.
        val deadline = SystemClock.uptimeMillis() + 10_000
        do for (down in directions) {
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            repeat(10) { if (node == null) { scroll(action); node = find(label) } }
        } while (node == null && forward == null && SystemClock.uptimeMillis() < deadline)
        val target = node?.let(::revealTarget)
        if (target?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id) == true) {
            // Android can accept this action in a stationary dialog. Sample the target even when it has no scroll container.
            awaitScrollEnd {
                val current = find(label)?.let(::revealTarget) ?: return@awaitScrollEnd null
                val container = generateSequence(current) { it.parent }.firstOrNull { it.isScrollable }
                listOf(Rect().also(current::getBoundsInScreen)) + container?.let(::childBounds).orEmpty()
            }
        }
        return waitFor(label)
    }

    private fun revealTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable } ?: node

    fun shell(command: String): String =
        automation.executeShellCommand(command).use { ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText().trim() }

    private fun childOrNull(node: AccessibilityNodeInfo, index: Int): AccessibilityNodeInfo? = try {
        if (index < node.childCount) node.getChild(index) else null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun childBounds(node: AccessibilityNodeInfo): List<Rect> =
        List(node.childCount) { index -> Rect().also { childOrNull(node, index)?.getBoundsInScreen(it) } }

    // A scroll action returns before its animation starts, and waitForIdle can return before the content moves.
    // After two frames the animation runs. Wait for two reads of the relevant bounds to agree.
    private fun awaitScrollEnd(readBounds: () -> List<Rect>?) {
        awaitFrames(2)
        var last: List<Rect>? = null
        waitUntil {
            val content = readBounds()
            (content != null && content == last).also { last = content }
        }
    }
    // A library label comes from the activity resources, which have the Russian app locale.
    fun closeDrawerLabel(scenario: ActivityScenario<*>): String {
        var label = ""
        scenario.onActivity { label = it.getString(androidx.compose.ui.R.string.close_drawer) }
        return label
    }
    fun composedNode(scenario: ActivityScenario<*>, match: (SemanticsConfiguration) -> Boolean): Boolean {
        var composed = false
        scenario.onActivity { activity -> composed = nodes(activity).any { match(it.config) } }
        return composed
    }
    /** The texts of the open page of Settings, its title first, in the order of the semantics tree. */
    fun detailTexts(scenario: ActivityScenario<*>): List<String> {
        val texts = ArrayList<String>()
        scenario.onActivity { activity ->
            fun visit(node: SemanticsNode) {
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { texts += it.text.trimEnd() }
                node.children.forEach(::visit)
                // The value of a read-only field comes after its label.
                node.config.getOrNull(SemanticsProperties.EditableText)?.let { texts += it.text.trimEnd() }
            }
            nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" }.forEach(::visit)
        }
        return texts
    }
    /** Main thread only: each composed node of the activity. */
    fun nodes(activity: Activity, merged: Boolean = false): List<SemanticsNode> {
        fun root(view: View): ViewRootForTest? = view as? ViewRootForTest
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
        return root(activity.window.decorView)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = merged)
    }
    private fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.trimEnd() == label || node.contentDescription?.toString() == label) return node
        repeat(node.childCount) { find(childOrNull(node, it), label)?.let { match -> return match } }
        return null
    }
    private fun first(node: AccessibilityNodeInfo?, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || match(node)) return node
        repeat(node.childCount) { first(childOrNull(node, it), match)?.let { found -> return found } }
        return null
    }
    private fun texts(node: AccessibilityNodeInfo?): List<String> = if (node == null) emptyList() else
        listOfNotNull(node.text?.toString(), node.contentDescription?.toString()) + (0 until node.childCount).flatMap { texts(node.getChild(it)) }
}
