package com.alpha.assistant.ui

import com.alpha.assistant.ui.world.LandEntry
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.SupportingPaneSceneStrategy
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.BitmapFactory
import com.alpha.assistant.agent.AgentChatHost
import com.alpha.assistant.agent.AgentPlanCard
import com.alpha.assistant.agent.AgentPhotoCard
import com.alpha.assistant.agent.AgentRunBar
import com.alpha.assistant.cloud.ImageInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.alpha.assistant.R
import com.alpha.assistant.courses.CourseLessonTitles
import com.alpha.assistant.courses.CoursePreparationState
import com.alpha.assistant.courses.steps
import com.alpha.assistant.courses.stored
import com.alpha.assistant.courses.CourseLibraryScreen
import com.alpha.assistant.courses.CourseSnapshot
import com.alpha.assistant.courses.CourseSourcedSlideGenerationHost
import com.alpha.assistant.data.Attachment
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.memory.MemoryScreen
import com.alpha.assistant.memory.MemoryInquiry
import com.alpha.assistant.memory.MemoryPanel
import com.alpha.assistant.memory.goalsEnabled
import androidx.activity.compose.BackHandler
import com.alpha.assistant.tools.ArtifactCard
import com.alpha.assistant.tools.GeneratedToolPreview
import com.alpha.assistant.tools.LocalMiniAppLiveAllowed
import com.alpha.assistant.tools.MiniAppActionDialogs
import com.alpha.assistant.tools.MiniAppActions
import com.alpha.assistant.tools.MiniAppLibrary
import com.alpha.assistant.tools.ToolsPane
import com.alpha.assistant.tools.miniAppDeviceUnlocked
import kotlinx.coroutines.launch

// Navigation 3 releases shared entries when a scene transition settles. With two instant
// transitions, the outgoing scene can keep the library entry and leave the next pane blank.
// Only the incoming pane fades in. Remove the outgoing content immediately, including private text.
private fun AnimatedContentTransitionScope<Scene<ShellRoute>>.shellTransition() =
    (if (initialState.entries.size > 1 || targetState.entries.size > 1) fadeIn(tween(100))
    else EnterTransition.None) togetherWith ExitTransition.None

private data class MiniAppOrigin(
    val destination: ShellDestination?,
    val conversationId: String?,
    val settingsSection: SettingsSection?,
    val automationRuleId: String?,
) : java.io.Serializable

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable fun AlphaShell(model: ShellViewModel) {
    KeyboardBackHandler()
    val context = LocalContext.current
    var destination by rememberSaveable { mutableStateOf<ShellDestination?>(null) }
    var guide by rememberSaveable { mutableStateOf(false) }
    var fromWorkspace by rememberSaveable { mutableStateOf(false) }
    var fromLearning by rememberSaveable { mutableStateOf(false) }
    var landFromWorkspace by rememberSaveable { mutableStateOf(false) }
    // «Создать в чате» of the automations: an empty chat that waits for the text.
    var automationChat by rememberSaveable { mutableStateOf(false) }
    // The page of Memory that the chat or Settings opened. Back on it returns there.
    var memoryEntry by rememberSaveable { mutableStateOf<MemoryPanel?>(null) }
    var memoryFromChat by rememberSaveable { mutableStateOf(false) }
    var memoryFromSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    val memory = model.memoryPage
    // Save navigation identifiers only. No draft, search, source text or permission enters saved instance state.
    rememberSaveable(saver = androidx.compose.runtime.saveable.Saver<com.alpha.assistant.memory.MemoryPageState, ArrayList<String>>(
        save = { ArrayList(it.navigation()) }, restore = { saved -> memory.apply { restoreNavigation(saved) } },
    )) { memory }
    var settingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    // The screen that Back shows after the list of Settings.
    var settingsOrigin by rememberSaveable { mutableStateOf<ShellDestination?>(null) }
    val memoryHost = androidx.activity.compose.LocalActivity.current
    androidx.lifecycle.compose.LifecycleStartEffect(model, memoryHost) {
        onStopOrDispose {
            if (memoryHost?.isChangingConfigurations != true) model.leaveMemorySession()
        }
    }
    val desk = rememberGoalDesk(model)
    val goalMode = desk.shows(model) && (desk.open || desk.composer != null)
    // The chat stays in view above a private capture. A course or a correction that starts there closes the goal mode.
    val goalRivals = listOf(model.courseEntry != null, model.courseSetup != null, model.agent.correction != null)
    LaunchedEffect(goalRivals) { if (destination == null && true in goalRivals) desk.hide(model) }
    LaunchedEffect(desk.views, desk.agents) { if (desk.views.isNotEmpty() || desk.agents.isNotEmpty()) model.world.reload() }
    MemoryWindowProtection(model, library = destination == ShellDestination.Memory || desk.open || desk.composer != null ||
        (desk.views.isNotEmpty() || desk.agents.isNotEmpty()) && (destination == null || destination == ShellDestination.Workspace), chat = destination == null)
    val updateHandoff = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.updates.handoffReturned()
    }
    var contextSheet by rememberSaveable { mutableStateOf(false) }
    var contextAnchor by remember { mutableStateOf<ContextMenuAnchor?>(null) }
    var contextPaneTop by remember { mutableFloatStateOf(0f) }
    var automationRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    val miniAppActions = remember { MiniAppActions() }
    var miniAppOrigin by rememberSaveable { mutableStateOf<MiniAppOrigin?>(null) }
    var refinementToolId by rememberSaveable { mutableStateOf<String?>(null) }
    val libraryOrigin = miniAppOrigin?.destination == ShellDestination.MiniApps
    fun captureMiniAppOrigin() = MiniAppOrigin(destination, model.snapshot.selectedId,
        settingsSection, automationRuleId)
    var libraryArchive by rememberSaveable { mutableStateOf(false) }
    val miniAppRequests = rememberSaveable(destination == ShellDestination.MiniApps) {
        mutableStateOf(emptyMap<String, String>())
    }
    var search by rememberSaveable { mutableStateOf("") }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // The page of one automation has its own header, and only its Back leaves an open editor.
    var automationPage by remember { mutableStateOf(false) }
    // Only the current foreground host can finish a course lookup. Switching tabs expires its token.
    val courseHostVisible = (destination == null || destination == ShellDestination.Workspace) &&
        !contextSheet && !model.loading && !model.loadFailed && model.courseSetup == null &&
        model.courseEntry?.inChat != true && memory.question == null && !goalMode
    val courseChatHost = remember(model, destination, courseHostVisible) { Any() }
    val shellLifecycle = LocalLifecycleOwner.current.lifecycle
    val shellState by shellLifecycle.currentStateFlow.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        val network = context.getSystemService(android.net.ConnectivityManager::class.java)
        if (!model.memoryStore.goalsEnabled() || network.getNetworkCapabilities(network.activeNetwork)
                ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) model.updates.check()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { memory.configureHome(null) }
    DisposableEffect(model, courseChatHost, shellLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> model.attachCourseChat(courseChatHost)
                Lifecycle.Event.ON_PAUSE -> model.detachCourseChat(courseChatHost)
                else -> Unit
            }
        }
        if (courseHostVisible) shellLifecycle.addObserver(observer)
        onDispose {
            shellLifecycle.removeObserver(observer)
            model.detachCourseChat(courseChatHost)
        }
    }
    LaunchedEffect(model.surfaceSequence) {
        // The model applies each entry once. So a recreation or a new activity applies no entry again, and a rotation keeps an open drawer open.
        if (model.surfacePending) {
            if (model.surfaceFromShare && (model.courseSetup != null || model.courseEntry != null || destination == ShellDestination.Courses)) {
                model.consumeSurface()
                android.widget.Toast.makeText(context, R.string.share_draft_course, android.widget.Toast.LENGTH_LONG).show()
                return@LaunchedEffect
            }
            automationChat = false
            model.dismissCourseSetup()
            model.closeChatCourse()
            desk.hide(model)
            model.surfaceGoal?.let { desk.showAgent(model, it, result = true) }
            model.surfaceGoal = null
            if (model.surfaceDestination != null) model.detachCourseChat(courseChatHost)
            if (destination == ShellDestination.Courses && model.surfaceDestination != ShellDestination.Courses) {
                model.cancelCourseRequests()
            }
            val target = model.surfaceDestination
            if (target != ShellDestination.Memory) memory.endQuestion()
            fromWorkspace = destination == ShellDestination.Workspace
            fromLearning = destination == ShellDestination.Memory && target == ShellDestination.Courses &&
                model.courseEntry?.request?.autoPrepare == false
            val refinement = model.surfaceRefinementToolId
            if (target == ShellDestination.MiniApps && model.tools.selectedId != null) {
                if (refinement != null && miniAppOrigin == null) {
                    destination = null
                } else {
                    if (miniAppOrigin == null) miniAppOrigin = captureMiniAppOrigin()
                    refinementToolId = refinement
                    destination = target
                }
            } else {
                miniAppOrigin = null
                refinementToolId = null
                if (target == ShellDestination.Settings && destination != target) settingsOrigin = destination
                destination = target
                settingsSection = SettingsSection.Ai
                automationRuleId = model.surfaceAutomationRuleId
            }
            model.consumeSurface()
            contextSheet = false
            drawerState.snapTo(DrawerValue.Closed)
        }
    }
    val semantic = com.alpha.assistant.semantic.SemanticRuntime.get(androidx.compose.ui.platform.LocalContext.current)
    val modelBytes by semantic.preparationBytes.collectAsState()
    val snapshot = model.snapshot
    val chatCourseEntry = model.courseEntry?.takeIf { it.inChat }
    val sourcedCourseGeneration = remember(model) { CourseSourcedSlideGenerationHost(model::generateSourcedCourseSlide) }
    LaunchedEffect(snapshot.selectedId) { if (snapshot.selectedId != null) automationChat = false }
    val newAutomation = automationChat && destination == null && snapshot.selectedId == null
    LaunchedEffect(model, snapshot.selectedId, destination, chatCourseEntry) {
        if (destination == null && chatCourseEntry == null) model.refreshChatCourses(snapshot.selectedId)
    }
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val window = LocalWindowInfo.current
    // Implementation choice: a window below 480 dp high is a phone in landscape, so the keyboard leaves room for one composer row only.
    // derivedStateOf keeps the keyboard animation from recomposing the shell in each frame.
    val imeVisible by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val compact = imeVisible && window.containerSize.height < with(density) { 480.dp.roundToPx() }
    val scope = rememberCoroutineScope()
    fun navigate(target: ShellDestination?) {
        fromLearning = false
        landFromWorkspace = false
        automationChat = false
        memoryEntry = null
        fromWorkspace = destination == ShellDestination.Workspace && target in setOf(
            ShellDestination.Courses, ShellDestination.Automations, ShellDestination.MiniApps)
        if (target != null) memory.endQuestion()
        model.invalidateRefinementHandoff()
        model.dismissCourseSetup()
        if (target != null) model.dismissAutomationSetup()
        model.closeChatCourse()
        desk.hide(model)
        if (target != null) model.detachCourseChat(courseChatHost)
        if (destination == ShellDestination.Courses && target != ShellDestination.Courses) model.cancelCourseRequests()
        contextSheet = false
        automationRuleId = null
        miniAppOrigin = null
        refinementToolId = null
        if (target == ShellDestination.Settings && destination != target) settingsOrigin = destination
        destination = target
        settingsSection = null
        focus.clearFocus()
    }
    fun openMiniApp() {
        val origin = miniAppOrigin ?: captureMiniAppOrigin()
        navigate(ShellDestination.MiniApps)
        miniAppOrigin = origin
    }
    fun openSettings(section: SettingsSection) {
        navigate(ShellDestination.Settings)
        settingsSection = section
    }
    fun openMemoryPage(page: MemoryPanel) {
        memoryFromChat = destination == null
        memoryFromSection = settingsSection
        navigate(ShellDestination.Memory)
        memory.openPage(page)
        memoryEntry = page
    }
    fun leaveMemoryPage() {
        memory.showPanel(MemoryPanel.LIBRARY)
        // The page of Memory was a step inside Settings, so Settings keeps the screen that Back shows after its list.
        val origin = settingsOrigin
        navigate(if (memoryFromChat) null else ShellDestination.Settings)
        if (!memoryFromChat) {
            settingsOrigin = origin
            settingsSection = memoryFromSection
        }
    }
    fun selectSettings(section: SettingsSection?) {
        if (section == SettingsSection.Memory) return openMemoryPage(MemoryPanel.SETTINGS)
        focus.clearFocus()
        // A second Back can come before the list is on the screen.
        if (section == null && settingsSection == null) navigate(settingsOrigin) else settingsSection = section
    }
    fun askMemory(fact: com.alpha.assistant.memory.MemoryFact?) {
        navigate(null)
        model.voice.stop()
        memory.startQuestion(fact)
    }
    fun newChat() {
        memory.endQuestion()
        model.select(null)
        model.dismissAutomationSetup()
        navigate(null)
    }
    fun newAutomationChat() {
        newChat()
        automationChat = true
    }
    fun openAutomation(id: String) {
        navigate(ShellDestination.Automations)
        automationRuleId = id
    }
    fun closeDrawer() { scope.launch { drawerState.close() } }
    // An overlay handler comes before NavDisplay and the entry handlers, so the drawer takes Back while it targets Open.
    val handler = remember { object : NavigationEventHandler<NavigationEventInfo.None>(NavigationEventInfo.None, false) { override fun onBackCompleted() = closeDrawer() } }
    // The composition reads targetValue, because a read inside SideEffect causes no recomposition.
    val drawerTargetsOpen = drawerState.targetValue == DrawerValue.Open
    // A cover display can gain focus after ON_RESUME and the unlock broadcast.
    // Read the same Android lock gate again at that boundary, never assume that focus implies unlock.
    val focusedGoalWindow = desk.enabled && window.isWindowFocused
    val deviceUnlocked = key(focusedGoalWindow) { miniAppDeviceUnlocked() }
    LaunchedEffect(focusedGoalWindow, deviceUnlocked) {
        if (focusedGoalWindow && deviceUnlocked) desk.refresh(model, invalidate = true)
    }
    SideEffect { handler.isBackEnabled = drawerTargetsOpen }
    // A swipe opens the drawer without «Меню», so the drawer also clears the focus, and the keyboard closes.
    LaunchedEffect(drawerTargetsOpen) { if (drawerTargetsOpen) focus.clearFocus() }
    val dispatcherOwner = checkNotNull(LocalNavigationEventDispatcherOwner.current)
    val dispatcher = dispatcherOwner.navigationEventDispatcher
    DisposableEffect(dispatcher) { dispatcher.addHandler(handler, NavigationEventDispatcher.PRIORITY_OVERLAY); onDispose { handler.remove() } }
    fun hasMiniAppDetail() = destination == ShellDestination.MiniApps &&
        (model.tools.selectedId != null || model.tools.selectedDraftId != null)
    val focusedMiniApp = hasMiniAppDetail()
    val editingMiniApp = focusedMiniApp && refinementToolId != null && refinementToolId == model.tools.selectedId
    fun closeMiniApp() {
        if (!hasMiniAppDetail()) return
        model.invalidateRefinementHandoff()
        val origin = miniAppOrigin
        model.tools.select(null)
        miniAppOrigin = null
        refinementToolId = null
        if (origin != null) {
            destination = origin.destination
            settingsSection = origin.settingsSection
            automationRuleId = origin.automationRuleId
            val current = model.snapshot
            if (current.selectedId != origin.conversationId) {
                model.select(origin.conversationId?.takeIf { id -> current.conversations.any { it.id == id } })
            }
        }
        focus.clearFocus()
    }
    fun back() {
        when {
            model.landShown && destination == null -> {
                model.world.close()
                model.select(null)
                if (landFromWorkspace) navigate(ShellDestination.Workspace)
            }
            newAutomation -> navigate(ShellDestination.Automations)
            focusedMiniApp -> closeMiniApp()
            destination == ShellDestination.Settings -> navigate(settingsOrigin)
            fromLearning && destination == ShellDestination.Courses -> navigate(ShellDestination.Memory)
            fromWorkspace && destination != null -> navigate(ShellDestination.Workspace)
            destination != null -> navigate(null)
            else -> model.select(null)
        }
    }
    val selectedTool = model.tools.tools.find { it.id == model.tools.selectedId }
    val hasArchive = model.tools.tools.any { it.saved && it.archived }
    val libraryLoaded = !model.tools.busy && !model.tools.storageUnavailable
    LaunchedEffect(hasArchive, libraryLoaded) {
        if (!hasArchive && libraryLoaded) libraryArchive = false
    }
    val selectedSpec = remember(selectedTool?.spec) { selectedTool?.let { com.alpha.assistant.tools.ToolSpec.availablePersisted(it.spec) } }
    var immersiveExited by rememberSaveable(selectedTool?.id, selectedTool?.revision, destination == ShellDestination.MiniApps) { mutableStateOf(false) }
    val previewingMiniApp = focusedMiniApp && model.tools.selectedDraftId != null
    val immersive = focusedMiniApp && !previewingMiniApp && !editingMiniApp && selectedTool?.archived == false &&
        selectedSpec?.presentation == "immersive" && !selectedSpec.threeScene && !immersiveExited
    val libraryVisible = destination == ShellDestination.MiniApps && !model.tools.storageUnavailable
    val systemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    var miniAppBackground by remember { mutableStateOf<Color?>(null) }
    VoiceVisibility(model.voice)
    LiveVoiceLifecycle(model)
    WeatherLocationAccess(model)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (model.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (model.loadFailed) {
            Column(Modifier.safeDrawingPadding().padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.load_failed), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.load_failed_text))
                AlphaButton(onClick = model::load) { Text(stringResource(R.string.retry)) }
            }
        } else if (guide && model.onboarding) {
            BackHandler { guide = false }
            OnboardingPane(model)
        } else AdaptiveShellLayout(
            immersive, previewingMiniApp || editingMiniApp, systemInsets,
            splitAutomations = destination == ShellDestination.Automations && !model.tools.storageUnavailable,
            pairSettings = destination == ShellDestination.Settings,
        ) { paneLayout ->
            val narrowRefinement = editingMiniApp && !paneLayout.paired
            LaunchedEffect(model.landShown, destination) {
                if (model.landShown && destination == ShellDestination.Workspace) {
                    navigate(null)
                    landFromWorkspace = true
                }
            }
            val chatVisible = destination == null || narrowRefinement
            val detailVisible = focusedMiniApp && !narrowRefinement
            val pairedLibrary = paneLayout.paired && libraryOrigin && !editingMiniApp
            val pairedChat = paneLayout.paired && !pairedLibrary
            val refinementChat = snapshot.selectedId.takeIf { editingMiniApp }?.let { ShellRoute.Chat(it) }
            val originChat = (if (focusedMiniApp && miniAppOrigin != null) miniAppOrigin?.conversationId else snapshot.selectedId)
                ?.let { ShellRoute.Chat(it) }?.takeUnless { it == refinementChat }
            val backStack = listOfNotNull(
                ShellRoute.Desktop,
                originChat,
                miniAppOrigin?.destination?.takeUnless { it == ShellDestination.MiniApps || !focusedMiniApp },
                ShellRoute.MiniAppLibrary.takeIf { libraryVisible && (!focusedMiniApp || libraryOrigin) },
                ShellRoute.NewChat.takeIf { newAutomation || pairedChat && previewingMiniApp && originChat == null && refinementChat == null },
                refinementChat,
                destination.takeUnless { narrowRefinement || (libraryVisible && !focusedMiniApp) },
                // The trail of a land covers the desk and the chat of its last lesson; the voice mode of a lesson shows the chat (knowledge map plan, job 1).
                model.world.topic?.takeIf { destination == null && model.landShown }?.let { ShellRoute.Land(it) },
            )
            val landOpen = model.landShown && destination == null
            val sceneStrategies = shellSceneStrategies(paneLayout)
            ShellModalDrawer({
                ShellDrawerSheet(drawerState, snapshot.conversations, snapshot.selectedId, destination, snapshot.userName.ifBlank { stringResource(R.string.profile) },
                    {
                        if (it == ShellDestination.MiniApps) model.tools.select(null)
                        navigate(it); closeDrawer()
                    }, { memory.endQuestion(); model.select(it); navigate(null); closeDrawer() }, { newChat(); closeDrawer() },
                    model::renameConversation, model::deleteConversation)
            }, drawerState = drawerState, gesturesEnabled = drawerState.isOpen || destination == null) {
                val drawingInsets = when {
                    immersive -> Modifier
                    paneLayout.tabletopGap != null -> Modifier.windowInsetsPadding(systemInsets)
                    else -> Modifier.windowInsetsPadding(systemInsets).imePadding()
                }
                // An open app alone on the screen also colors the system bar areas.
                val screenBackground = miniAppBackground.takeIf { detailVisible && !paneLayout.paired }
                SystemBarIcons(screenBackground)
                // The page of a goal from the talk has its own Back. On a wide window the rail stays.
                val goalPage = goalMode && desk.open && desk.agent != null
                val primary = !landOpen && !detailVisible && !narrowRefinement && chatCourseEntry == null &&
                    model.courseSetup == null && Home.entries.any { it.destination == destination }
                BoxWithConstraints(Modifier.fillMaxSize().then(screenBackground?.let { Modifier.background(it) } ?: Modifier).then(drawingInsets)) {
                    // A landscape cover screen can be less than 360 dp tall after system insets.
                    val rail = primary && maxWidth >= 600.dp && (maxWidth >= 660.dp || maxHeight < 360.dp)
                    val shortRail = rail && maxHeight < 400.dp
                    val bottomBar = primary && !goalPage && !rail && !imeVisible && maxHeight >= 240.dp
                    Row(Modifier.fillMaxSize()) {
                        if (rail) HomeNavigation(destination, true, ::navigate, shortRail)
                        Column(Modifier.weight(1f).fillMaxHeight().onGloballyPositioned {
                            if (chatVisible) contextPaneTop = it.boundsInWindow().top
                        }) {
                            if (!detailVisible && !goalPage && !compact && (!libraryVisible || narrowRefinement) &&
                                destination != ShellDestination.Search && destination != ShellDestination.Settings &&
                                destination != ShellDestination.Courses && !automationPage && (!primary || destination == null) && !landOpen) {
                                val title = stringResource(if (chatVisible) R.string.app_name else destination?.title ?: R.string.app_name)
                                ShellTopBar(title.takeUnless { rail && !shortRail && chatVisible }, onMenu = { focus.clearFocus(); scope.launch { drawerState.open() } },
                                    onNewChat = if (destination == null && snapshot.selectedId != null) ::newChat else null,
                                    tab = destination == null)
                                if (chatVisible && !imeVisible) OfflineNotice()
                            }
                            @Composable fun SaveFailure() {
                                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                                            StatusLine(Glyph.Close, MaterialTheme.colorScheme.onErrorContainer, stringResource(R.string.save_failed), Modifier.weight(1f).then(PoliteLiveRegion))
                                        }
                                        TextButton(onClick = model::retrySave, colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text(stringResource(R.string.retry)) }
                                    }
                                }
                            }
                            UpdateNotice(model.updates, visible = !immersive && !compact && destination != ShellDestination.Settings) {
                                openSettings(SettingsSection.Updates)
                            }
                            if (model.saveFailed && !immersive && !compact && !pairedChat) SaveFailure()
                            AppKeyWordListening(model, chatVisible && chatCourseEntry == null && !goalMode && memory.question == null && model.memoryReview == null &&
                                !memory.reviewingChatFact && !guide && !drawerTargetsOpen && !contextSheet,
                                Modifier.align(Alignment.CenterHorizontally))
                            val assistantGoal = !goalMode && deviceUnlocked && !compact && desk.shows(model) &&
                                destination == null && !landOpen && !model.liveVoice.active && memory.question == null &&
                                model.agent.correction == null && model.courseSetup == null && model.courseEntry == null &&
                                snapshot.selected?.refinementTargetId == null
                            // The empty Assistant owns the card, so the goal slot never shows a second one.
                            val emptyGoal = assistantGoal && backStack.last() == ShellRoute.Desktop && (desk.featured() != null || desk.waiting() != null)
                            val goalHome = emptyGoal && !contextSheet && model.memoryReview == null &&
                                !memory.reviewingChatFact
                            val preparedResults: (@Composable () -> Unit)? =
                                if (destination != ShellDestination.Workspace || goalMode || !deviceUnlocked || compact) null
                                // The preparation of a course is work of Alphy also for a person with no goals.
                                else ({ if (desk.shows(model)) GoalLibrary(model, desk, workspace = true) else WorkList(model, desk) })
                            val goalExtra: (@Composable () -> Unit)? = when {
                                goalMode || !deviceUnlocked || compact || !desk.shows(model) -> null
                                assistantGoal && !emptyGoal -> ({ GoalConversation(model, desk) })
                                else -> null
                            }
                            GoalSlot(Modifier.fillMaxWidth().weight(1f), goalExtra) {
                                // A recording of the composer microphone continues while the shell shows a composer.
                                val voiceShown = chatVisible || pairedChat || desk.composer != null
                                LaunchedEffect(voiceShown) { if (!voiceShown) model.voice.stop() }
                                // The voice mode screen is over the chat. A screen of the shell that leaves the chat ends the mode without a status,
                                // and it clears the status of an earlier end. It keeps a mode that the sheet started (review m3).
                                val shellActivity = androidx.activity.compose.LocalActivity.current
                                LaunchedEffect(chatVisible) {
                                    if (!chatVisible && (!model.liveVoice.active || model.ownsLiveVoice(shellActivity))) model.endLiveVoice()
                                }
                                // Navigation 3 retains each entry by content key when the scene changes.
                                val currentLayout by rememberUpdatedState(paneLayout)
                                val currentSnapshot by rememberUpdatedState(snapshot)
                                val currentImmersive by rememberUpdatedState(immersive)
                                val currentCompact by rememberUpdatedState(compact)
                                val currentLibraryOrigin by rememberUpdatedState(libraryOrigin)
                                val currentPairedLibrary by rememberUpdatedState(pairedLibrary)
                                val currentPairedChat by rememberUpdatedState(pairedChat)
                                val currentChatVisible by rememberUpdatedState(chatVisible)
                                val currentLibraryArchive by rememberUpdatedState(libraryArchive && hasArchive)
                                val currentHasArchive by rememberUpdatedState(hasArchive)
                                val currentGoalHome by rememberUpdatedState(goalHome)
                                val currentPreparedResults by rememberUpdatedState(preparedResults)
                                val goalsListed by rememberUpdatedState(!goalMode && deviceUnlocked && !compact)
                                @Composable fun ChatEntry(conversation: Conversation?) {
                                    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("chat").then(
                                        if (currentLayout.tabletopGap != null) Modifier.imePadding() else Modifier,
                                    )) {
                                        val paired = currentPairedChat
                                        val compactComposer = currentCompact || (imeVisible && maxHeight < 250.dp)
                                        Column(Modifier.fillMaxSize().onGloballyPositioned {
                                            if (paired) contextPaneTop = it.boundsInWindow().top
                                        }, horizontalAlignment = Alignment.CenterHorizontally) {
                                            if (paired && model.saveFailed && !compactComposer) SaveFailure()
                                            ChatPane(model, conversation, ::openMiniApp,
                                                settings = { openSettings(SettingsSection.Ai) }, modifier = Modifier.weight(1f).testTag("chat-content"),
                                                actions = miniAppActions, openAutomation = ::openAutomation,
                                                pairedToolId = model.tools.selectedId.takeIf { paired },
                                                pairedDraftId = model.tools.selectedDraftId.takeIf { paired },
                                                // The voice layer covers the chat, so its cards run no app and the stage gets the one drawing slot.
                                                showLivePreviews = (paired || currentChatVisible) && !(model.liveVoice.active && model.ownsLiveVoice(shellActivity)),
                                                resumeCourse = if (destination == null) model::resumeChatCourse else null)
                                            if (paired) Composer(model, { contextSheet = true }, Modifier.widthIn(max = 620.dp).testTag("composer"),
                                                compact = compactComposer, destination = model.agent.correction, onContextAnchorChanged = { contextAnchor = it },
                                                settings = { openSettings(SettingsSection.Ai) })
                                        }
                                    }
                                }
                                // The tool and capability gates read RESUMED as "Alphy is in the foreground". NavDisplay holds a scene at STARTED
                                // during its transition, so each entry in the back stack keeps the shell lifecycle. A leaving entry is CREATED, as in Navigation 3.
                                val shellLifecycle = LocalLifecycleOwner.current
                                val currentBackStack by rememberUpdatedState(backStack)
                                val liveEntries by rememberUpdatedState(backStack.takeLast(if (paneLayout.paired) 2 else 1))
                                val liveUncovered by rememberUpdatedState(deviceUnlocked && !drawerTargetsOpen && !drawerState.isOpen &&
                                    !contextSheet && model.requestError == null && !model.liveVoice.active &&
                                    miniAppActions.request == null && miniAppActions.restore == null && model.chatAutomationSetup == null)
                                val desktopVisible by rememberUpdatedState(destination == ShellDestination.Workspace &&
                                    model.courseEntry == null && liveUncovered && shellState == Lifecycle.State.RESUMED)
                                // Each entry<…> needs clazzContentKey = { it.toString() }, or it stays CREATED.
                                val keepShellLifecycle = remember(shellLifecycle, dispatcherOwner) { NavEntryDecorator<ShellRoute> { entry ->
                                    val maxLifecycle = if (currentBackStack.any { it.toString() == entry.contentKey }) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
                                    CompositionLocalProvider(
                                        LocalLifecycleOwner provides rememberLifecycleOwner(maxLifecycle, shellLifecycle),
                                        LocalNavigationEventDispatcherOwner provides dispatcherOwner,
                                        LocalMiniAppLiveAllowed provides (liveUncovered && liveEntries.any { it.toString() == entry.contentKey }),
                                    ) { entry.Content() }
                                } }
                                // NavDisplay gives each entry fixed constraints. The Box loosens them, so a pane keeps its maximum width and stays centered.
                                val centerEntry = remember { NavEntryDecorator<ShellRoute> { entry -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { entry.Content() } } }
                                if (goalMode) {
                                    BackHandler { desk.back(model) }
                                    if (deviceUnlocked) {
                                        if (desk.open) GoalPanel(model, desk, { id -> model.tools.select(id); openMiniApp() }, ::openAutomation)
                                        else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                                            if (chatVisible && !compact && !pairedChat) Box(Modifier.weight(1f)) {
                                                ChatEntry(snapshot.selected)
                                            } else Spacer(Modifier.weight(1f))
                                            GoalCapture(model, desk, compact)
                                        }
                                    } else Text(stringResource(R.string.goal_unlock), Modifier.padding(24.dp))
                                } else if (chatVisible && memory.question != null) {
                                    MemoryInquiry(memory, openSource = { fact ->
                                        memory.openQuestionResult(fact)
                                        navigate(ShellDestination.Memory)
                                    })
                                } else NavDisplay(backStack, Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter, onBack = ::back,
                                    transitionSpec = { shellTransition() },
                                    popTransitionSpec = { shellTransition() },
                                    sceneStrategies = sceneStrategies,
                                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), keepShellLifecycle, centerEntry), entryProvider = entryProvider {
                                    entry<ShellRoute.Desktop>(clazzContentKey = { it.toString() }) {
                                        Box(Modifier.testTag("desktop")) {
                                            if (currentGoalHome) GoalHome(model, desk) else
                                            AssistantWelcome(model, connect = { openSettings(SettingsSection.Ai) },
                                                ask = { askMemory(null) },
                                                note = { navigate(ShellDestination.Memory); memory.openEditor() })
                                        }
                                    }
                                    // The route gives the conversation, so a chat keeps its messages during its exit animation.
                                    entry<ShellRoute.Chat>(clazzContentKey = { it.toString() }, metadata = ListDetailSceneStrategy.listPane()) { route ->
                                        ChatEntry(currentSnapshot.conversations.find { it.id == route.id })
                                    }
                                    entry<ShellRoute.NewChat>(clazzContentKey = { it.toString() }, metadata = SupportingPaneSceneStrategy.mainPane()) {
                                        ChatEntry(null)
                                    }
                                    entry<ShellRoute.Land>(clazzContentKey = { it.toString() }) {
                                        LandEntry(model, ::back)
                                    }
                                    entry<ShellRoute.MiniAppLibrary>(clazzContentKey = { it.toString() },
                                        metadata = ListDetailSceneStrategy.listPane() +
                                            ListDetailSceneStrategy.preferredPaneSize(width = 320.dp)) {
                                        Box(Modifier.fillMaxSize()) {
                                            MiniAppLibrary(model.tools, currentLibraryArchive, currentHasArchive, onArchiveChange = {
                                                if (currentLibraryArchive != it) {
                                                    libraryArchive = it
                                                    model.tools.select(null)
                                                }
                                            }, onOpen = ::openMiniApp, onMenu = {
                                                focus.clearFocus()
                                                scope.launch { drawerState.open() }
                                            }, settings = { navigate(ShellDestination.Settings) })
                                            if (currentPairedLibrary && currentLayout.wide) {
                                                VerticalDivider(Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                                    color = MaterialTheme.colorScheme.outlineVariant)
                                            }
                                        }
                                    }
                                    entry<ShellDestination>(clazzContentKey = { it.toString() }, metadata = { route ->
                                        if (route == ShellDestination.MiniApps) {
                                            ListDetailSceneStrategy.detailPane() + SupportingPaneSceneStrategy.supportingPane()
                                        } else emptyMap()
                                    }) { route ->
                                        when (route) {
                                            ShellDestination.MiniApps -> Box(Modifier.fillMaxSize().clipToBounds().testTag("mini-app")) {
                                                if (model.tools.storageUnavailable) ToolLibraryUnavailablePane()
                                                else Surface(Modifier.fillMaxSize()) {
                                                    ToolsPane(model.tools, currentSnapshot.selectedId.takeUnless { currentLibraryOrigin }, miniAppActions, miniAppRequests,
                                                        accept = model::acceptToolDraft,
                                                        refine = model::refineTool, immersive = currentImmersive,
                                                        alignDetailStart = currentPairedLibrary && currentLayout.wide,
                                                        standalone = !currentLayout.paired,
                                                        exitImmersive = { immersiveExited = true },
                                                        settings = { openSettings(SettingsSection.Ai) },
                                                        close = ::closeMiniApp, goToChat = { navigate(null) },
                                                        appBackground = { miniAppBackground = it })
                                                }
                                            }
                                            ShellDestination.Memory -> MemoryScreen(memory, ask = ::askMemory, newGoal = if (desk.shows(model)) ({ desk.capture(model) }) else null, courses = {
                                                com.alpha.assistant.memory.MemoryCourses(model.courseStore, model::openLearningCourse)
                                            }, onMenu = { focus.clearFocus(); scope.launch { drawerState.open() } },
                                                leave = if (memoryEntry == memory.panel) ::leaveMemoryPage else null,
                                                goals = { GoalToggle(model) },
                                                goalList = if (goalsListed) ({ GoalLibrary(model, desk, workspace = false) }) else null, profile = { NameSettings(model) })
                                            ShellDestination.Workspace -> DesktopPane(model, ::navigate, isDesktopVisible = desktopVisible,
                                                onMenu = { focus.clearFocus(); scope.launch { drawerState.open() } },
                                                preparedResults = currentPreparedResults)
                                            ShellDestination.Search -> SearchPane(
                                                currentSnapshot.conversations, search, { search = it },
                                                select = { if (model.openHistoryResult(it)) navigate(null) }, retrieve = model::searchHistory,
                                                rename = model::renameConversation, delete = model::deleteConversation, clear = model::clearHistory,
                                                back = ::back, focusReady = destination == ShellDestination.Search && drawerState.isClosed && !drawerTargetsOpen,
                                            )
                                            ShellDestination.Automations -> if (model.tools.storageUnavailable) ToolLibraryUnavailablePane()
                                                else com.alpha.assistant.automations.AutomationsPane(model.tools,
                                                    openRuleId = automationRuleId, showAll = { automationRuleId = null },
                                                    split = currentLayout.automationSplit, createInChat = ::newAutomationChat, exit = ::back,
                                                    chatTitle = model::automationChatTitle, provider = model.accountProvider?.displayName,
                                                    onPage = { automationPage = it }, agentTest = model::testAutomation)
                                            ShellDestination.Courses -> CourseLibraryScreen(
                                                model.courseStore, model.courseController, onExit = ::back,
                                                tutor = model.courseTutor, generation = model.courseGeneration,
                                                nextGeneration = model.courseNextGeneration,
                                                refinement = model.courseRefinement, sourcedGeneration = sourcedCourseGeneration,
                                                entryRequest = model.courseEntry?.takeUnless { it.inChat }?.request,
                                                onEntryHandled = model::courseEntryHandled, composerModel = model,
                                            )
                                            ShellDestination.Settings -> SettingsPane(
                                                model, settingsSection, currentLayout.settingsHinge, ::selectSettings,
                                                openUpdateInstaller = { model.updates.handoff { updateHandoff.launch(it) } },
                                                openAccess = { openMemoryPage(MemoryPanel.ACCESS) }, guide = { navigate(null); guide = true },
                                                bar = !currentCompact, openMenu = { focus.clearFocus(); scope.launch { drawerState.open() } },
                                            )
                                        }
                                    }
                                })
                            }
                            if (destination == ShellDestination.Search) modelBytes?.let { bytes ->
                                Text(stringResource(R.string.semantic_preparing), Modifier.padding(horizontal = 16.dp))
                                LinearProgressIndicator(progress = { bytes.toFloat() / com.alpha.assistant.semantic.MODEL_BYTES }, modifier = Modifier.fillMaxWidth())
                            }
                            if (chatVisible && !landOpen && !goalMode) Composer(model, { contextSheet = true },
                                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 620.dp).fillMaxWidth().testTag("composer"),
                                compact = compact, onContextAnchorChanged = { contextAnchor = it },
                                destination = memory.question?.composer ?: model.agent.correction ?: model.courseSetup?.composer,
                                placeholder = when {
                                    memory.question != null -> R.string.res_local_ask
                                    newAutomation -> R.string.automation_chat_prompt
                                    else -> R.string.res_ask
                                }, focus = newAutomation,
                                settings = { openSettings(SettingsSection.Ai) }, memoryAccess = { openMemoryPage(MemoryPanel.ACCESS) },
                                liveVoice = memory.question == null)
                            if (bottomBar) HomeNavigation(destination, false, ::navigate)
                        }
                    }
                }
            }
        }
        if (model.liveVoice.active && model.ownsLiveVoice(androidx.activity.compose.LocalActivity.current)) LiveVoiceLayer(model,
            snapshot.selected, compact = false,
            openTool = { id -> model.tools.select(id); openMiniApp() }, openAutomation = ::openAutomation,
            settings = { openSettings(SettingsSection.Ai) }, onEnd = { model.endLiveVoice() })
        TalkAreaPage(model)
    }
    model.memoryReview?.let { MemoryReviewDialog(model, it) }
    com.alpha.assistant.memory.SuggestionDialogs(model.memoryPage.suggestions)
    if (destination == null && chatCourseEntry != null) key(chatCourseEntry.request.requestId) {
        CourseLibraryScreen(model.courseStore, model.courseController,
            onExit = { model.closeChatCourse(chatCourseEntry.request.requestId) },
            modifier = Modifier.size(0.dp),
            tutor = model.courseTutor, generation = model.courseGeneration,
            nextGeneration = model.courseNextGeneration,
            refinement = model.courseRefinement, sourcedGeneration = sourcedCourseGeneration,
            entryRequest = chatCourseEntry.request, composerModel = model,
            onOutlineApplied = model::updateChatCourse)
    }
    MiniAppActionDialogs(model.tools, miniAppActions)
    model.requestError?.let { error ->
        AlertDialog(onDismissRequest = model::clearRequestError, title = { Text(stringResource(R.string.send_failed)) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(error) } }, confirmButton = { TextButton(onClick = model::clearRequestError) { Text(stringResource(R.string.understood)) } })
    }
    val importMemory = com.alpha.assistant.memory.rememberMemoryImport(memory, immediate = false) { navigate(ShellDestination.Memory) }
    if (contextSheet && !model.loadFailed && !model.loading) {
        ReviewedContextDialog(model, contextAnchor, contextPaneTop, destination = model.courseSetup?.composer,
            importMemory = importMemory, openCapture = {
                model.voice.stop()
                memory.showPanel(com.alpha.assistant.memory.MemoryPanel.LIBRARY)
                navigate(ShellDestination.Memory)
                memory.captureMenu = true
            }) {
            contextSheet = false
        }
    }
    if (destination == null || editingMiniApp) ChatSetupDialogs(model)
}

@Composable internal fun ChatSetupDialogs(model: ShellViewModel) {
    val automationSetup = model.chatAutomationSetup?.takeIf { it.conversationId == model.snapshot.selectedId }
    if (automationSetup != null) key(automationSetup) {
        ChatSetupDialog(model::dismissAutomationSetup) {
            com.alpha.assistant.automations.AutomationsPane(model.tools, chatSetup = automationSetup.definition, chatSetupId = automationSetup.messageId,
                finishSetup = model::dismissAutomationSetup, chatTitle = model::automationChatTitle, provider = model.accountProvider?.displayName,
                agentTest = model::testAutomation)
        }
    }
    if (model.memoryPage.reviewingChatFact) {
        ChatSetupDialog(model.memoryPage::cancelEditor) {
            MemoryScreen(model.memoryPage)
        }
    }
}

@Composable private fun ChatSetupDialog(dismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge, content = content)
    }
}

@Composable private fun CoursePlanCard(model: ShellViewModel, setup: ShellCourseSetup) {
    val outline = setup.outline?.outline
    val working = setup.requesting || setup.saving
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (setup.lastChange.isNotEmpty()) {
            Surface(Modifier.align(Alignment.End), shape = MaterialTheme.shapes.large, color = colors.secondaryContainer) {
                Text(setup.lastChange, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
        Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Resonance(Modifier.size(28.dp),
                        if (working) ResonanceState.Working else ResonanceState.Waiting,
                        ResonanceContext.Learning)
                    Text(stringResource(when {
                        setup.saving -> R.string.res_status_save_course
                        setup.requesting -> R.string.res_status_outline
                        else -> R.string.shell_course_review
                    }), PoliteLiveRegion, style = AlphaStyle.label, color = colors.onSurfaceVariant)
                }
                Text(setup.input.topic, style = AlphaStyle.readingTitle)
                if (outline?.stored == true) CourseLessonTitles(outline) else Text(stringResource(R.string.shell_course_level_value, setup.input.level),
                    style = MaterialTheme.typography.bodySmall)
                if (outline != null && !outline.stored) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(outline.lessons, key = { it.id }) { lesson ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                HorizontalDivider(color = colors.outlineVariant)
                                Text(lesson.title, style = AlphaStyle.heading)
                                lesson.slides.forEach { Text(it.goal, style = AlphaStyle.small, color = colors.onSurfaceVariant) }
                            }
                        }
                    }
                }
                setup.error?.let { Text(stringResource(it), color = colors.error) }
                setup.outline?.absence?.let {
                    StatusLine(Glyph.Cloud, colors.onSurfaceVariant, stringResource(when (it) {
                        com.alpha.assistant.courses.StoreAbsence.NOT_CONNECTED -> R.string.shell_course_store_absent
                        com.alpha.assistant.courses.StoreAbsence.NO_ANSWER -> R.string.shell_course_store_failed
                    }))
                }
                if (outline != null) {
                    AlphaButton(onClick = { model.startPreparedCourse(setup.id) }, enabled = !working && !model.attachmentBusy,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (outline.stored) R.string.course_prepare else R.string.shell_course_start))
                    }
                    if (outline.stored) Text(stringResource(R.string.course_prepare_time, courseMinutes(outline.steps().size)), Modifier.fillMaxWidth(),
                        style = AlphaStyle.small, color = colors.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                } else if (!working) {
                    AlphaButton(onClick = { model.requestCoursePlan(setup.id) }, enabled = !model.attachmentBusy) {
                        Text(stringResource(R.string.shell_course_plan))
                    }
                }
                TextButton(onClick = { model.cancelCourseSetup(setup.id) }, enabled = !setup.saving) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
        Text(stringResource(R.string.shell_course_refine_in_chat), style = MaterialTheme.typography.bodySmall)
    }
}

/** The main body with a bounded goal region below it. The composer and navigation keep their space. */
@Composable private fun GoalSlot(modifier: Modifier, extra: (@Composable () -> Unit)?, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        val limit = maxHeight * 0.62f
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter, content = content)
            if (extra != null) Box(Modifier.widthIn(max = 620.dp).heightIn(max = limit).verticalScroll(rememberScrollState())) { extra() }
        }
    }
}

@Composable private fun ToolLibraryUnavailablePane() {
    Text(stringResource(R.string.tool_library_unavailable), Modifier.padding(24.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable internal fun ChatPane(model: ShellViewModel, conversation: Conversation?, tools: () -> Unit,
    settings: () -> Unit, modifier: Modifier = Modifier, actions: MiniAppActions? = null,
    openAutomation: (String) -> Unit, pairedToolId: String? = null, pairedDraftId: String? = null,
    showLivePreviews: Boolean = true, resumeCourse: ((String) -> Unit)? = null) {
    AgentChatHost(model.agent, conversation?.id)
    val cardActions = actions ?: remember { MiniAppActions() }
    val scope = rememberCoroutineScope()
    var shareText by rememberSaveable { mutableStateOf<String?>(null) }
    var linkError by remember { mutableStateOf(false) }
    if (linkError) ChatLinkErrorDialog { linkError = false }
    Column(modifier.fillMaxHeight().widthIn(max = 620.dp).fillMaxWidth()) {
        if (model.agent.historyFailed) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.res_history_failed), Modifier.weight(1f).then(PoliteLiveRegion), style = AlphaStyle.small)
                TextButton(onClick = model.agent::retryHistory) { Text(stringResource(R.string.retry)) }
            }
        }
        AgentRunBar(model.agent)
        if (conversation != null) {
            val chat = conversation
            val phonePhotos = model.agent.keptPhotos(chat.id)
            val phonePlan = model.agent.plan?.takeIf { it.conversationId == chat.id }
            model.tools.error?.let { error ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (model.tools.errorCode in com.alpha.assistant.cloud.KEY_ERRORS) {
                        TextButton(onClick = settings) { Text(stringResource(R.string.open_settings)) }
                    }
                    TextButton(onClick = model.tools::clearError) { Text(stringResource(R.string.tool_dialog_close)) }
                }
            }
            val courses = if (resumeCourse == null) emptyList() else model.chatCourses.filter { it.setup.originatingConversationId == chat.id }
            val plan = model.courseSetup?.takeIf { resumeCourse != null && it.input.originatingConversationId == chat.id }
            val openTool: (String) -> Unit = { id -> model.tools.select(id); tools() }
            val listState = key(chat.id) { rememberLazyListState() }
            val latestUserMessage = chat.messages.lastOrNull { it.role == "user" }?.id
            var observedUserMessage by rememberSaveable(chat.id) { mutableStateOf(latestUserMessage) }
            val openCourse = model.courseEntry?.takeIf { it.inChat && resumeCourse != null }?.request?.courseId
            var returnToCourse by rememberSaveable(chat.id) { mutableStateOf<String?>(null) }
            LaunchedEffect(chat.id, latestUserMessage) {
                if (observedUserMessage != latestUserMessage) {
                    observedUserMessage = latestUserMessage
                    listState.requestScrollToItem(0)
                }
            }
            LaunchedEffect(chat.id, plan?.id, phonePlan?.id, phonePlan?.revision, phonePlan?.phase) {
                if (plan != null || phonePlan != null) listState.requestScrollToItem(0)
            }
            // The voice mode shows the card on its own stage.
            val talkCard = model.talkEntry(chat.id).takeIf { !model.liveVoice.active }
            LaunchedEffect(chat.id, talkCard) { if (talkCard != null) listState.requestScrollToItem(0) }
            LaunchedEffect(chat.id, openCourse, courses, chat.messages.size) {
                if (openCourse != null) {
                    returnToCourse = openCourse
                } else if (returnToCourse != null) {
                    val index = courses.asReversed().indexOfFirst { it.id == returnToCourse }
                    if (index >= 0) {
                        returnToCourse = null
                        listState.requestScrollToItem(chat.messages.size + index)
                    }
                }
            }
            val target = model.historyTarget
            LaunchedEffect(chat.id, target) {
                if (target?.conversationId == chat.id && !target.draft) {
                    val index = chat.messages.asReversed().indexOfFirst { it.id == target.messageId }
                    if (index >= 0) {
                        val before = listOfNotNull(plan, phonePlan, talkCard).size + phonePhotos.size
                        listState.scrollToItem(index + before)
                    }
                    model.consumeHistoryTarget(target)
                }
            }
            val chatMessages = stringResource(R.string.chat_messages)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = chatMessages },
                    state = listState, reverseLayout = true, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.Top)) {
                    if (talkCard != null) item(key = "talk-card") { TalkCardView(model, chat.id, onStage = false) }
                    if (phonePlan != null) {
                        item(key = "agent-plan-${phonePlan.id}") { AgentPlanCard(model.agent, phonePlan) }
                    }
                    if (plan != null) item(key = "course-plan-${plan.id}") { CoursePlanCard(model, plan) }
                    items(phonePhotos, key = { "agent-photo-${it.planId}-${it.step}" }) { photo ->
                        AgentPhotoCard(model.agent, chat.id, photo)
                    }
                    items(chat.messages.asReversed(), key = { it.id }) { message ->
                        ChatMessageItem(model, chat, message, cardActions, openTool, openAutomation, showLivePreviews, pairedToolId,
                            pairedDraftId, share = { shareText = it }, settings = settings, linkError = { linkError = true })
                    }
                    if (resumeCourse != null) items(courses.asReversed(), key = { "course-${it.id}" }) { course ->
                        ChatCourseCard(
                            course, model, resume = { resumeCourse(course.id) },
                            openOutline = { model.openChatCourseOutline(course.id) },
                            refineOutline = { model.openChatCourseOutline(course.id, refine = true) },
                        )
                    }

                }
                if (listState.canScrollBackward) {
                    FilledTonalButton(onClick = { scope.launch { listState.scrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.chat_jump_latest))
                    }
                }
            }
        }
    }
    if (actions == null) MiniAppActionDialogs(model.tools, cardActions)
    shareText?.let { ShareTextToNotes(it) { shareText = null } }
}

/** One message of [chat] with its mini-app card or preview. The chat list and the voice mode card show it (spec 5.2.3). */
@Composable internal fun ChatMessageItem(model: ShellViewModel, chat: Conversation, message: Message, cardActions: MiniAppActions,
    openTool: (String) -> Unit, openAutomation: (String) -> Unit, showLivePreviews: Boolean, pairedToolId: String?,
    pairedDraftId: String?, share: (String) -> Unit, settings: () -> Unit, linkError: () -> Unit, errorText: String? = null) {
    Column(Modifier.fillMaxWidth().padding(start = if (message.role == "user") 25.dp else 0.dp)) {
        val assistant = message.role == "assistant"
        val canRetry = assistant && message.status in setOf("error", "cancelled", "interrupted")
        val canCancelQueued = assistant && message.status == "queued"
        ChatMessageCard(
            message,
            fragment = if (message.status == "streaming") model.activeAnswer(message.id) else null,
            publicUpdate = if (message.status == "generating") model.activePublicGenerationUpdate(message.id) else null,
            weatherLocationBusy = model.weatherLocationBusy && model.activeConversationId == chat.id,
            retry = if (canRetry) ({ model.retry(message.id) }) else null,
            retryEnabled = model.snapshot.selectedId == chat.id,
            cancelQueued = if (canCancelQueued) ({ model.cancelRequest(message.id) }) else null,
            chooseRefinement = { toolId -> model.chooseRefinementTarget(message.id, toolId) },
            share = { share(message.text) },
            settings = settings,
            linkError = linkError,
            errorText = errorText,
        )
        if (message.provenance == com.alpha.assistant.data.MessageProvenance.MEMORY_DERIVED && message.text.isNotEmpty()) {
            if (message.memoryIds.isNotEmpty()) message.memoryProvider?.let { provider ->
                Text(stringResource(R.string.cloud_used, provider), Modifier.padding(start = 32.dp, top = 6.dp),
                    style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            message.memoryIds.forEachIndexed { index, id ->
                TextButton(onClick = { model.openMemoryRecord(id) }, modifier = Modifier.padding(start = 32.dp)) {
                    Text(stringResource(R.string.res_review_source, index + 1))
                }
            }
        }
        if (message.toolId != null && message.toolRevision != null) {
            Spacer(Modifier.height(8.dp))
            ArtifactCard(model.tools, message.toolId, cardActions, openTool, openAutomation,
                compact = !showLivePreviews || message.toolId == pairedToolId)
        } else if (message.status == "generating") {
            message.toolOperationId?.let { draftId ->
                if (showLivePreviews && draftId != pairedDraftId) {
                    GeneratedToolPreview(model.tools.drafts.find { it.id == draftId }, model.tools.previewFor(draftId))
                }
            }
        }
        message.automationDraft?.let { draft ->
            Spacer(Modifier.height(8.dp))
            ChatAutomationCard(message.id, draft, model.tools, { model.openAutomationDraft(message) }, openAutomation)
        }
        if (message.status == "not_sent") Text(stringResource(R.string.chat_message_not_sent),
            Modifier.padding(start = 5.dp, top = 6.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A link of a chat message did not open. */
@Composable internal fun ChatLinkErrorDialog(dismiss: () -> Unit) = AlertDialog(
    onDismissRequest = dismiss,
    title = { Text(stringResource(R.string.chat_link_error)) },
    text = { Text(stringResource(R.string.chat_link_error_detail)) },
    confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.understood)) } },
)

/** The automation that a reply prepared. The card shows the saved automation with the ID of the message, else the [draft] of the message. */
@Composable private fun ChatAutomationCard(id: String, draft: String, tools: com.alpha.assistant.tools.ToolController, openDraft: () -> Unit, open: (String) -> Unit) {
    val stored by desktopAutomations(tools.automationDatabase)
    val rules = stored?.getOrNull()
    val rule = rules?.find { it.rule.id == id }?.rule
    val definition = rule?.definition ?: remember(draft) {
        runCatching { com.alpha.assistant.automations.AutomationDefinition.parse(org.json.JSONObject(draft)) }.getOrNull()
    } ?: return
    AlphaCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(definition.name, style = AlphaStyle.readingTitle)
            if (rules != null) com.alpha.assistant.automations.AutomationStatus(rule)
            Text(com.alpha.assistant.automations.automationTriggerSummary(definition), style = AlphaStyle.label)
            Text(com.alpha.assistant.automations.actionText(definition, tools), style = AlphaStyle.small,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
            AlphaButton(onClick = { if (rule == null) openDraft() else open(rule.id) }, enabled = rules != null) {
                Text(stringResource(if (rule == null) R.string.automation_open_draft else R.string.automation_open))
            }
        }
    }
}

/** Rounded up to five minutes. A slide with its checks takes about one minute. */
private fun courseMinutes(slides: Int) = (slides / 5 + 1) * 5

@Composable private fun ChatCourseCard(
    course: CourseSnapshot,
    model: ShellViewModel,
    resume: () -> Unit,
    openOutline: () -> Unit,
    refineOutline: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Resonance(Modifier.padding(top = 8.dp).size(27.dp), context = ResonanceContext.Learning)
        AlphaCard(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(course.setup.topic, style = AlphaStyle.readingTitle)
                val prepared = model.courseWork[course.id]
                if (prepared != null) CoursePreparationState(model, course, prepared, resume) else {
                    Text(stringResource(R.string.res_interactive_course), style = AlphaStyle.label, color = muted)
                    Text(stringResource(R.string.shell_course_progress, course.progress.completedSlides, course.progress.totalSlides),
                        style = AlphaStyle.small, color = muted)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (prepared == null) AlphaButton(onClick = resume) {
                        Text(stringResource(R.string.shell_course_continue))
                        Spacer(Modifier.width(6.dp))
                        AlphaIcon(Glyph.Chevron, Modifier.size(18.dp), color = LocalContentColor.current)
                    }
                    TextButton(onClick = openOutline) { Text(stringResource(R.string.shell_course_open_outline)) }
                    TextButton(onClick = refineOutline) { Text(stringResource(R.string.course_refinement_open)) }
                }
            }
        }
    }
}

@Composable internal fun ImagePreview(attachment: Attachment, modifier: Modifier = Modifier.size(76.dp)) {
    if (attachment.mime == com.alpha.assistant.tools.three.ThreeSceneAssets.ATTACHMENT_MIME) {
        Text(attachment.name, modifier, style = MaterialTheme.typography.bodySmall)
        return
    }
    if(attachment.contextText != null) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(attachment.contextText,Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val resolver = LocalContext.current.contentResolver
    val preview by produceState<ImageBitmap?>(null, attachment.uri) {
        value = withContext(Dispatchers.IO) { runCatching {
            val bytes = ImageInput.read(resolver, attachment)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 200)
            })?.asImageBitmap()
        }.getOrNull() }
    }
    if (preview != null) Image(preview!!, contentDescription = stringResource(R.string.image_preview, attachment.name), modifier = modifier.clip(AlphaStyle.block))
    else Text(stringResource(R.string.image_preview_unavailable, attachment.name), style = MaterialTheme.typography.bodySmall)
}

/** Light or dark system bar icons for an app background that differs from the shell. */
@Composable private fun SystemBarIcons(background: Color?) {
    val view = LocalView.current
    DisposableEffect(view, background) {
        val window = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()?.window
        val bars = if (background == null || window == null) null else androidx.core.view.WindowCompat.getInsetsController(window, view)
        val statusBefore = bars?.isAppearanceLightStatusBars
        val navigationBefore = bars?.isAppearanceLightNavigationBars
        if (bars != null && background != null) {
            bars.isAppearanceLightStatusBars = background.luminance() >= 0.5f
            bars.isAppearanceLightNavigationBars = background.luminance() >= 0.5f
        }
        onDispose {
            if (bars != null && statusBefore != null && navigationBefore != null) {
                bars.isAppearanceLightStatusBars = statusBefore
                bars.isAppearanceLightNavigationBars = navigationBefore
            }
        }
    }
}
