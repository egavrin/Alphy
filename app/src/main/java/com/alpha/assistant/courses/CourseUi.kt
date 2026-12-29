package com.alpha.assistant.courses

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import com.alpha.assistant.tools.ImmersiveSystemBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.alpha.assistant.tools.LocalToolKeepsPage
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaField
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alpha.assistant.R
import com.alpha.assistant.data.Attachment
import com.alpha.assistant.data.Draft
import com.alpha.assistant.tools.ArtifactSnapshot
import com.alpha.assistant.tools.NativeLiveInput
import com.alpha.assistant.tools.NativeToolSurface
import com.alpha.assistant.tools.ToolContent
import com.alpha.assistant.tools.ToolUiCatalog
import com.alpha.assistant.ui.AdaptiveShellLayout
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.CourseComposer
import com.alpha.assistant.ui.ComposerState
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.GlyphButton
import com.alpha.assistant.ui.Resonance
import com.alpha.assistant.ui.ResonanceContext
import com.alpha.assistant.ui.ResonanceState
import com.alpha.assistant.ui.RussianHyphenation
import com.alpha.assistant.ui.SheetBackHandler
import com.alpha.assistant.ui.ShellViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal enum class CourseEntryDestination { OUTLINE, REACHED_SLIDE }

/** Use a new request ID for each host selection. A host overlay can exit to its underlying route. */
internal data class CourseEntryRequest(
    val requestId: String,
    val courseId: String,
    val destination: CourseEntryDestination,
    val exitToHostOnBack: Boolean = false,
    val refineOutline: Boolean = false,
    val autoPrepare: Boolean = true,
)

/** The caller owns the injected store and controller. */
@Composable
internal fun CourseLibraryScreen(
    store: CourseStore,
    controller: CourseController,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    tutor: CourseTutorHost? = null,
    generation: CourseSlideGenerationHost? = null,
    onStartCourse: (() -> Unit)? = null,
    entryRequest: CourseEntryRequest? = null,
    onEntryHandled: (String) -> Unit = {},
    refinement: CourseOutlineRefinementHost? = null,
    sourcedGeneration: CourseSourcedSlideGenerationHost? = null,
    composerModel: ShellViewModel? = null,
    onOutlineApplied: (CourseSnapshot) -> Unit = {},
    nextGeneration: CourseNextGenerationHost? = null,
) {
    val presentation = remember(store, controller) { CoursePresentation(store, controller) }
    val scope = rememberCoroutineScope()
    var courseId by rememberSaveable { mutableStateOf<String?>(null) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var returnToHost by rememberSaveable { mutableStateOf(false) }
    var prepareOnEntry by rememberSaveable { mutableStateOf(true) }
    var refining by rememberSaveable { mutableStateOf(false) }
    var heldAnswerId by rememberSaveable { mutableStateOf<String?>(null) }
    var draftSlideId by rememberSaveable { mutableStateOf<String?>(null) }
    var draftText by rememberSaveable { mutableStateOf("") }
    var draftOrder by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<CoursePage?>(null) }
    // An earlier slide that the learner opens again. The reached page stays loaded, so its next slide stays prepared.
    var reviewIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var reviewed by remember { mutableStateOf<CoursePage.Slide?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by rememberSaveable { mutableIntStateOf(0) }
    var generationJob by remember { mutableStateOf<Job?>(null) }
    var generationAttempts by rememberSaveable { mutableStateOf(hashMapOf<String, String>()) }
    var handledEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    val handleEntry by rememberUpdatedState(onEntryHandled)
    val reachedSlide = page as? CoursePage.Slide
    val slide = reviewed ?: reachedSlide
    val nextRequest = reachedSlide?.nextRequest
    // A course of the store is made whole before it plays, so this player only reads its slides.
    val pendingSlide = page as? CoursePage.Unavailable
    val storedCourse = (slide?.course ?: pendingSlide?.course)?.takeIf { it.outline.stored }
    val nextHost = nextGeneration.takeIf { storedCourse == null }
    val context = LocalContext.current
    val imageGeneration = remember(context) { com.alpha.assistant.images.ImageGeneration(context.applicationContext) }
    val imageDefinition = slide?.imageDefinition
    var imageError by remember(slide?.course?.id, slide?.step?.slide?.id, slide?.course?.outlineRevision) { mutableStateOf<String?>(null) }
    var nextRetry by remember(presentation, nextRequest, nextHost) { mutableIntStateOf(0) }
    var nextPreparation by remember(presentation, nextRequest, nextHost, nextRetry) {
        mutableStateOf<CourseNextPreparation?>(null)
    }
    LaunchedEffect(presentation, nextRequest, nextHost, nextRetry) {
        if (nextRequest != null) {
            val result = withContext(Dispatchers.IO) { presentation.prepareNext(nextRequest, nextHost) }
            ensureActive()
            nextPreparation = result
        }
    }
    // A preparation can fail before the answer, where the page shows no notice. The correct answer starts it once more.
    val answered = reachedSlide?.feedback?.correct == true
    LaunchedEffect(nextRequest, answered) {
        if (answered && nextPreparation == CourseNextPreparation.Failed) {
            nextPreparation = null
            nextRetry++
        }
    }
    // The slide that the learner can see now, with its scene open.
    var shownSlide by remember { mutableStateOf<String?>(null) }
    // The slide whose picture the learner touched.
    var touchedSlide by remember { mutableStateOf<String?>(null) }
    composerModel?.let { SlideNarration(it, slide?.takeIf { playing && it.step.slide.id == shownSlide }, touchedSlide) }
    val currentSlide by rememberUpdatedState(slide)
    val tutorSession = remember(slide?.course?.id, slide?.step?.slide?.id, tutor, composerModel) {
        CourseTutorSession(scope, composerModel) { draft, history ->
            val reached = checkNotNull(currentSlide)
            val host = checkNotNull(tutor)
            val request = withContext(Dispatchers.IO) { store.tutorRequest(reached, draft, history) }
            currentCoroutineContext().ensureActive()
            host.answer(request)
        }
    }
    val lessonScroll = key(slide?.course?.id, slide?.step?.slide?.id) { rememberScrollState() }
    DisposableEffect(tutorSession) {
        onDispose { tutorSession.close() }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
    }

    fun startGeneration(pending: CoursePage.Unavailable, retry: Boolean) {
        val host = generation ?: return
        val request = pending.generationRequest ?: return
        if (generationJob != null || pending.course.outline.stored) return
        generationAttempts = HashMap(generationAttempts).apply { put(request.courseId, pending.generationReach) }
        notice = 0
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withContext(Dispatchers.IO) { presentation.generate(pending, host, retry) }
                ensureActive()
                page = result.page
                if (result.page is CoursePage.Slide) {
                    generationAttempts = HashMap(generationAttempts).apply { remove(request.courseId) }
                }
                if (result.reloaded) notice = R.string.course_reloaded
            } finally {
                if (generationJob === coroutineContext[Job]) generationJob = null
            }
        }
        generationJob = task
        task.start()
    }

    fun show(loaded: CoursePage, generateOnReach: Boolean) {
        val pending = loaded as? CoursePage.Unavailable
        if (pending?.issue == CourseSlideIssue.MISSING &&
            generationAttempts[pending.course.id] == pending.generationReach
        ) {
            page = pending.copy(issue = CourseSlideIssue.GENERATION_INTERRUPTED)
            return
        }
        page = loaded
        if (generateOnReach && pending?.issue == CourseSlideIssue.MISSING) startGeneration(pending, retry = false)
    }

    fun navigate(id: String?, play: Boolean = false, exitToHost: Boolean = false, autoPrepare: Boolean = true,
        refine: Boolean = false,
    ) {
        stopGeneration()
        courseId = id
        playing = play
        returnToHost = exitToHost
        prepareOnEntry = autoPrepare
        refining = refine
        heldAnswerId = null
        draftSlideId = null
        draftText = ""
        draftOrder = arrayListOf()
        notice = 0
        page = null
        reviewIndex = null
        reviewed = null
        refresh++
    }

    // An index at or after the reached slide returns to it.
    fun review(index: Int) {
        reviewIndex = index.takeIf { it in 0 until (reachedSlide?.number ?: 1) - 1 }
        if (reviewIndex == null) reviewed = null
    }

    fun back() {
        if (busy) return
        when {
            refining -> refining = false
            returnToHost -> {
                tutorSession.close()
                navigate(null)
                onExit()
            }
            playing -> navigate(courseId)
            courseId != null -> navigate(null)
            else -> onExit()
        }
    }

    fun update(answerId: String? = null, work: suspend () -> CoursePlayerUpdate) {
        if (busy) return
        busy = true
        if (answerId != null) heldAnswerId = answerId
        notice = 0
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    ensureActive()
                    work()
                }
                when (result) {
                    is CoursePlayerUpdate.Open -> {
                        if (result.reloaded && result.page is CoursePage.Unavailable && page is CoursePage.Slide) {
                            nextPreparation = CourseNextPreparation.Stale
                        } else {
                            show(result.page, generateOnReach = false)
                            if (result.reloaded || (result.page as? CoursePage.Slide)?.feedback?.correct != true) {
                                heldAnswerId = null
                            }
                            if (result.reloaded) notice = R.string.course_reloaded
                        }
                    }
                    CoursePlayerUpdate.SaveFailed -> {
                        if (answerId != null) heldAnswerId = null
                        notice = R.string.course_save_failed
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(presentation, entryRequest) {
        val request = entryRequest ?: return@LaunchedEffect
        if (handledEntryId == request.requestId) return@LaunchedEffect
        val available = withContext(Dispatchers.IO) { presentation.outline(request.courseId) is CoursePage.Outline }
        snapshotFlow { busy }.first { !it }
        val dismissMissingOverlay = !available && request.exitToHostOnBack && courseId == null
        if (available) {
            navigate(
                request.courseId,
                play = request.destination == CourseEntryDestination.REACHED_SLIDE,
                exitToHost = request.exitToHostOnBack,
                refine = request.refineOutline,
                autoPrepare = request.autoPrepare,
            )
        } else if (!dismissMissingOverlay) {
            notice = R.string.course_entry_unavailable
        }
        handledEntryId = request.requestId
        handleEntry(request.requestId)
        if (dismissMissingOverlay) onExit()
    }
    LaunchedEffect(presentation, courseId, playing, refresh) {
        val id = courseId
        val play = playing
        val held = heldAnswerId
        val prepare = prepareOnEntry
        val loaded = withContext(Dispatchers.IO) {
            when {
                id == null -> presentation.library()
                play -> presentation.player(id, held)
                else -> presentation.outline(id)
            }
        }
        show(loaded, generateOnReach = play && prepare)
    }
    // A learner who is ahead of the preparation sees each slide as soon as it is made.
    LaunchedEffect(composerModel?.courseWork) {
        if (storedCourse == null) return@LaunchedEffect
        if (pendingSlide != null) refresh++ else if (nextPreparation == CourseNextPreparation.Unavailable) nextRetry++
    }
    LaunchedEffect(presentation, courseId, playing, reviewIndex, refresh) {
        val id = courseId
        val index = reviewIndex
        val loaded = if (id != null && playing && index != null) withContext(Dispatchers.IO) { presentation.review(id, index) } else null
        reviewed = loaded
        if (loaded == null && index != null) {
            reviewIndex = null
            notice = R.string.course_load_failed
        }
    }
    val fullWindow = playing || returnToHost
    val hostedEntryPending = entryRequest?.let { it.exitToHostOnBack && it.requestId != handledEntryId } == true
    BackHandler(enabled = !fullWindow && (courseId != null || hostedEntryPending)) { back() }

    val backLabel = when {
        returnToHost -> R.string.course_exit
        playing -> R.string.course_back_to_outline
        courseId != null -> R.string.course_back_to_library
        else -> R.string.course_exit
    }
    // The page of a course has its topic. A course that still loads has no title yet.
    val pageTitle = when (val current = page) {
        is CoursePage.Outline -> current.course.setup.topic
        is CoursePage.Complete -> current.course.setup.topic
        is CoursePage.Unavailable -> current.course.setup.topic
        else -> if (courseId == null) stringResource(R.string.course_learning) else null
    }
    // The picture fills the window on the stage. A long text, a typed answer, and a slide that failed are pages.
    val staged = when (val current = reviewed ?: page) {
        is CoursePage.Slide -> remember(current.ui, current.state, current.prompt) { current.onStage }
        is CoursePage.Unavailable -> current.course.outline.stored || generationJob != null
        else -> false
    }
    // The next slide of a course that is made during the play can fail. A made course has nothing to say here.
    val nextProblem = when (nextPreparation) {
        CourseNextPreparation.Unavailable -> R.string.course_next_unavailable
        CourseNextPreparation.Stale -> R.string.course_next_changed
        CourseNextPreparation.Failed -> R.string.course_next_failed
        else -> null
    }?.takeIf { storedCourse == null && reviewed == null && reachedSlide?.passed == true && nextRequest != null }
    @Composable
    fun Notices(modifier: Modifier) {
        if (notice != 0) CourseNotice(stringResource(notice), modifier)
        if (composerModel?.slideVoice?.unreadable == true) CourseNotice(stringResource(R.string.course_voice_russian_only), modifier)
        if (storedCourse == null) imageError?.let { CourseNotice(it, modifier) }
        if (nextProblem != null) CourseNotice(stringResource(nextProblem), modifier, when (nextPreparation) {
            CourseNextPreparation.Stale -> R.string.course_reload
            CourseNextPreparation.Failed -> R.string.course_generation_retry
            else -> null
        }) {
            if (nextPreparation == CourseNextPreparation.Stale) refresh++ else {
                nextPreparation = null
                nextRetry++
            }
        }
    }
    @Composable
    fun PageContent(sceneCovered: Boolean = false) {
        when (val current = reviewed ?: page) {
            null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            CoursePage.LoadFailed -> CourseRecovery(R.string.course_load_failed) { refresh++ }
            is CoursePage.Library -> SavedCourses(current.courses, onStartCourse,
                onPlay = { navigate(it, play = true) },
                onRefine = if (refinement == null || composerModel == null) null else ({ navigate(it, refine = true) })) { navigate(it) }
            is CoursePage.Outline -> SavedOutline(
                current.course,
                refinement,
                composerModel,
                refining,
                onRefining = { refining = it },
                onApplying = { busy = it },
                onApplied = {
                    page = CoursePage.Outline(it)
                    onOutlineApplied(it)
                },
                onResume = { navigate(current.course.id, play = true, exitToHost = returnToHost) },
                sourceAction = {
                    // The slides of a store course have the sources of the store, so they need no web search.
                    if (sourcedGeneration != null && current.course.outline.steps().none { it.slide.sources.isNotEmpty() }) {
                        CourseOutlineSourceAction(
                            current.course, presentation, sourcedGeneration, generation,
                            onPrepared = {
                                navigate(current.course.id, play = true, exitToHost = returnToHost, autoPrepare = false)
                            },
                            onReload = { refresh++ },
                        )
                    }
                },
            )
            is CoursePage.Complete -> {
                Column(Modifier.fillMaxWidth().padding(top = 40.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Surface(Modifier.size(96.dp), shape = AlphaStyle.pill, color = AlphaStyle.colors(isSystemInDarkTheme()).success.soft) {
                        Box(contentAlignment = Alignment.Center) { AlphaIcon(Glyph.Check, Modifier.size(48.dp), color = AlphaStyle.colors(isSystemInDarkTheme()).success.onSoft) }
                    }
                    Text(stringResource(R.string.course_complete), style = AlphaStyle.title)
                    CourseProgressText(current.course.progress)
                    if (!returnToHost) AlphaButton(onClick = { navigate(null) }) { Text(stringResource(R.string.course_back_to_library)) }
                }
            }
            is CoursePage.Unavailable -> if (staged) CourseStage(StageNav(current.course, current.course.progress.completedSlides + 1, ready = false, busy = true, speaking = false, {}, {})) {
                // The slides of a store course are made whole before the play, so only a preparation that stopped has something to press.
                val stored = current.course.outline.stored
                val running = composerModel?.courseWork?.get(current.course.id)?.state == CoursePrepared.State.RUNNING
                StageSlots(if (stored) "" else stringResource(R.string.course_generation_waiting), null, live = !stored, control = when {
                    !stored -> ({
                        AlphaButton(onClick = {
                            stopGeneration()
                            page = current.copy(issue = CourseSlideIssue.GENERATION_INTERRUPTED)
                        }, outlined = true) { Text(stringResource(R.string.course_generation_cancel)) }
                    })
                    composerModel == null || running -> null
                    else -> ({ AlphaButton(onClick = { composerModel.prepareCourse(current.course.id) }) { Text(stringResource(R.string.course_prepare_again)) } })
                })
            } else {
                CourseGenerationPage(
                    current,
                    hostAvailable = generation != null,
                    onRetry = { startGeneration(current, retry = true) },
                    onReload = { refresh++ },
                )
            }
            is CoursePage.Slide -> key(current.course.id, current.step.slide.id) {
                val imageFailure by rememberUpdatedState(stringResource(R.string.image_provider_error))
                LaunchedEffect(store, slide?.course?.id, slide?.step?.slide?.id, slide?.course?.outlineRevision, imageDefinition?.json, sceneCovered) {
                    val reached = slide ?: return@LaunchedEffect
                    val definition = imageDefinition ?: return@LaunchedEffect
                    val intent = definition.lessonImageIntent ?: return@LaunchedEffect
                    val selection = imageGeneration.settings.selection() ?: return@LaunchedEffect
                    if (sceneCovered) return@LaunchedEffect
                    val courseId = reached.course.id
                    val slideId = reached.step.slide.id
                    val revision = reached.course.outlineRevision
                    val cleared = definition.withLessonImage(null)
                    val lease = imageGeneration.lease()
                    try {
                        val claimed = withContext(Dispatchers.IO) {
                            val job = kotlinx.coroutines.currentCoroutineContext()
                            store.replaceReachedDefinition(courseId, revision, slideId, definition.json, cleared.json) {
                                job.isActive && imageGeneration.settings.isCurrent(selection)
                            }
                        }
                        if (!claimed) return@LaunchedEffect
                        val image = imageGeneration.generate("learn:$courseId:$revision:$slideId", listOf(intent), selection, 1).single()
                        val updated = definition.withLessonImage(null, image)
                        val saved = withContext(Dispatchers.IO) {
                            val job = kotlinx.coroutines.currentCoroutineContext()
                            store.replaceReachedDefinition(courseId, revision, slideId, cleared.json, updated.json) {
                                job.isActive && imageGeneration.settings.isCurrent(selection)
                            }
                        }
                        if (saved) {
                            val current = page as? CoursePage.Slide
                            if (current?.course?.id == courseId && current.step.slide.id == slideId && current.course.outlineRevision == revision) {
                                page = current.copy(imageDefinition = updated)
                            }
                        }
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        imageError = (failure as? com.alpha.assistant.images.ImageFailure)?.message
                            ?: imageFailure
                    } finally {
                        lease.close()
                    }
                }
                val slideId = current.step.slide.id
                val savedAnswer = current.feedback?.answer
                fun currentText() = if (draftSlideId == slideId) draftText else (savedAnswer as? CourseAnswer.FillIn)?.text.orEmpty()
                fun currentOrder() = if (draftSlideId == slideId) draftOrder else (savedAnswer as? CourseAnswer.Order)?.optionIds.orEmpty()
                fun submit(answer: CourseAnswer) {
                    if (page !== current) return
                    val requestId = UUID.randomUUID().toString()
                    update(requestId) { presentation.submit(current, requestId, answer) }
                }
                // A page does not go on while a live control of its scene has a value that the scene did not take.
                var editing by remember { mutableStateOf(false) }
                val scene = remember(controller, current.course.id, current.course.revision, current.step.slide.id, current.scene?.json) {
                    current.scene?.let { controller.sceneHost(current) }
                }
                fun next() {
                    if (current.review) review(current.number) else {
                        val prepared = nextPreparation as? CourseNextPreparation.Ready
                        update { presentation.next(current, prepared) }
                    }
                }
                val nav = StageNav(current.course, current.number, ready = current.passed && !editing && (current.course.outline.stored || current.nextRequest == null ||
                    nextPreparation is CourseNextPreparation.Ready), busy = busy, speaking = composerModel?.slideVoice?.speaking == true,
                    onBack = { review(current.number - 2) }, onNext = ::next)
                LaunchedEffect(scene, scene?.touched) { touchedSlide = slideId.takeIf { scene?.touched == true } }
                if (staged) CourseStage(nav) {
                    if (scene != null) CourseScene(scene, !busy && !sceneCovered, 0.dp, { shownSlide = slideId }, onEditing = {}, stage = true)
                    else {
                        LaunchedEffect(Unit) { shownSlide = slideId }
                        // A slide with no picture keeps the last picture of its lesson. Null until the saved slides are read.
                        val pictured by produceState(current.takeIf { it.pictured }) {
                            if (value == null) value = withContext(Dispatchers.IO) { presentation.pictureBefore(current) } ?: current
                        }
                        // The picture of the slide itself can come later, or change.
                        val shown = if (current.pictured) current else pictured
                        StageStill(current, busy, if (shown == null) null else ({ StagePicture(shown, controller, sceneCovered) })) { submit(CourseAnswer.Choice(it)) }
                    }
                } else CourseSlidePlayer(
                    slide = current,
                    sceneHost = scene,
                    busy = busy,
                    sceneCovered = sceneCovered,
                    text = currentText(),
                    order = currentOrder(),
                    onChoice = { submit(CourseAnswer.Choice(it)) },
                    onText = {
                        draftSlideId = slideId
                        draftText = it
                        draftOrder = arrayListOf()
                    },
                    onOrder = {
                        draftSlideId = slideId
                        draftText = ""
                        draftOrder = ArrayList(it)
                    },
                    onSubmit = {
                        // A draft can change before the button recomposes.
                        current.prompt?.answerFor(currentText(), currentOrder())?.let(::submit)
                    },
                    onEditing = { editing = it },
                    scroll = lessonScroll,
                    onShown = { shownSlide = slideId },
                    nav = nav,
                )
            }
        }
    }
    if (fullWindow) {
        Dialog(onDismissRequest = { if (tutorSession.open) tutorSession.close() else back() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            ImmersiveSystemBars(true)
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                CoursePlayerLayout(
                    session = tutorSession,
                    slide = slide,
                    composerModel = composerModel.takeIf { tutor != null },
                    backLabel = backLabel,
                    busy = busy,
                    onBack = ::back,
                    onReview = ::review,
                    pending = pendingSlide,
                    staged = staged,
                    slidePane = { sceneCovered ->
                        if (slide == null && pendingSlide == null) {
                            CoursePageFrame(Modifier.fillMaxSize(), pageTitle, backLabel, busy, notice, ::back) { PageContent() }
                        } else if (staged) Box(Modifier.fillMaxSize()) {
                            PageContent(sceneCovered)
                            Column(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(top = STAGE_BAR, start = 16.dp, end = 16.dp),
                                Arrangement.spacedBy(8.dp)) { Notices(Modifier) }
                        } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                            Notices(Modifier.padding(bottom = 8.dp))
                            PageContent(sceneCovered)
                        }
                    },
                )
            }
        }
    } else {
        CoursePageFrame(modifier.fillMaxWidth(), pageTitle, backLabel, busy, notice, ::back) { PageContent() }
    }
}

/**
 * The voice of the player: it tells [slide] each time the slide comes on the screen, then answers a graded answer. Another slide, a closed
 * player, and a paused app stop it. The microphone also stops it, because the voice must not sound into a recording.
 */
@Composable
private fun SlideNarration(model: ShellViewModel, slide: CoursePage.Slide?, touchedSlide: String?) {
    val voice = model.slideVoice
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val on = state.isAtLeast(Lifecycle.State.RESUMED) && !voice.muted
    val listening = model.voice.active || model.liveVoice.active
    val narration = slide?.narration
    val id = slide?.step?.slide?.id
    // An answer from before the slide came on the screen gets no reply again.
    val earlier = remember(id, on) { slide?.feedback }
    val answer = slide?.feedback?.takeIf { it != earlier }
    // What came of a touch is told after it, and an earlier slide that comes back starts from its text.
    val touched = narration?.after != null && id == touchedSlide
    LaunchedEffect(id, on, answer, touched) {
        val text = when (answer?.correct) { null -> if (touched) narration?.after else narration?.text; true -> narration?.correct; false -> narration?.wrong }
        if (on && !listening && text != null) voice.say(text) { narration?.let { model.courseSounds.ofSlide(slide.course.id, it, text) } } else voice.stop()
    }
    LaunchedEffect(listening) { if (listening) voice.stop() }
    DisposableEffect(voice) { onDispose { voice.leave() } }
}

@Composable
private fun CoursePageFrame(
    modifier: Modifier,
    title: String?,
    backLabel: Int,
    busy: Boolean,
    notice: Int,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The header and the margins of the page of the mini-apps.
    Column(modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CourseBack(backLabel, busy, onBack)
            if (title != null) Text(title, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge.merge(RussianHyphenation), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (notice != 0) Text(stringResource(notice), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            content()
        }
    }
}

@Composable
private fun CourseBack(label: Int, busy: Boolean, onBack: () -> Unit) {
    val back = stringResource(label)
    IconButton(onClick = onBack, enabled = !busy, modifier = Modifier.size(48.dp).semantics { contentDescription = back }) {
        AlphaIcon(Glyph.Back)
    }
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CoursePlayerLayout(
    session: CourseTutorSession,
    slide: CoursePage.Slide?,
    composerModel: ShellViewModel?,
    backLabel: Int,
    busy: Boolean,
    onBack: () -> Unit,
    onReview: (Int) -> Unit,
    pending: CoursePage.Unavailable?,
    staged: Boolean,
    slidePane: @Composable (Boolean) -> Unit,
) {
    var mapOpen by rememberSaveable(slide?.course?.id) { mutableStateOf(false) }
    val currentPane = rememberUpdatedState(slidePane)
    val pane = remember { movableContentOf<Boolean> { covered -> currentPane.value(covered) } }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    AdaptiveShellLayout(immersive = false, pairApp = slide != null, systemInsets = insets, minimumPairWidth = 640.dp) { layout ->
        val safe = Modifier.fillMaxSize().windowInsetsPadding(insets)
        val voice = composerModel?.slideVoice
        if (slide == null) {
            val bar: @Composable () -> Unit = {
                if (pending != null) StageBar(pending.course, pending.step, pending.course.progress.completedSlides + 1, null, voice, busy, backLabel, staged, onBack, {}, {})
            }
            if (staged) StageFrame(Modifier.fillMaxSize(), speaking = false, slide = null, bar) { pane(false) }
            else Column(safe.imePadding()) {
                bar()
                pane(false)
            }
            return@AdaptiveShellLayout
        }

        @Composable fun Chat(modifier: Modifier) {
            CourseTutorPanel(session, composerModel, slide.step.lessonTitle, modifier)
        }

        @Composable fun Lesson(covered: Boolean = false, modifier: Modifier = Modifier.fillMaxSize()) {
            val bar: @Composable () -> Unit = {
                StageBar(slide.course, slide.step, slide.number, slide, voice, busy && !session.open, backLabel, staged, onBack,
                    onLessons = { mapOpen = true }, onChat = { if (session.open) session.close() else session.show() })
            }
            if (staged) StageFrame(modifier, voice?.speaking == true, slide.step.slide.id, bar) { pane(mapOpen || covered) }
            else Column(modifier) {
                bar()
                Box(Modifier.fillMaxWidth().weight(1f)) { pane(mapOpen || covered) }
            }
        }

        val tabletopGap = layout.tabletopGap
        if (tabletopGap != null) {
            val density = LocalDensity.current
            Column(safe) {
                Lesson(modifier = Modifier.fillMaxWidth().height(with(density) { tabletopGap.first.toDp() }))
                if (session.open) {
                    Spacer(Modifier.height(with(density) { (tabletopGap.last - tabletopGap.first + 1).toDp() }))
                    Chat(Modifier.weight(1f).imePadding())
                }
            }
        } else if (layout.wide && (session.open || layout.verticalHinge != null)) {
            val directive = PaneScaffoldDirective(
                maxHorizontalPartitions = 2,
                horizontalPartitionSpacerSize = 16.dp,
                maxVerticalPartitions = 1,
                verticalPartitionSpacerSize = 0.dp,
                defaultPanePreferredWidth = 280.dp,
                defaultPanePreferredHeight = 320.dp,
                excludedBounds = listOfNotNull(layout.verticalHinge),
                shouldAutoFocusCurrentDestination = false,
            )
            val value = ThreePaneScaffoldValue(PaneAdaptedValue.Expanded, PaneAdaptedValue.Expanded, PaneAdaptedValue.Hidden)
            SupportingPaneScaffold(directive = directive, value = value, mainPane = { Lesson() },
                supportingPane = { if (session.open) Chat(Modifier.fillMaxSize()) else Box(Modifier.fillMaxSize()) },
                modifier = safe.imePadding())
        } else {
            // Only a page keeps away from the edges of the window.
            Lesson(covered = session.open, modifier = if (staged) Modifier.fillMaxSize() else safe.imePadding())
            if (session.open) {
                val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val scope = rememberCoroutineScope()
                ModalBottomSheet(
                    onDismissRequest = session::close,
                    sheetState = sheet,
                    properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
                ) {
                    SheetBackHandler(sheet, scope, close = session::close)
                    Chat(Modifier.fillMaxHeight(0.85f))
                }
            }
        }
        if (mapOpen) {
            Dialog(onDismissRequest = { mapOpen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                AdaptiveShellLayout(immersive = false, pairApp = false, systemInsets = insets) {
                    Box(safe.padding(16.dp), contentAlignment = Alignment.Center) {
                        Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight(0.8f),
                            shape = MaterialTheme.shapes.large) {
                            CourseLessonIndex(slide, onOpen = { mapOpen = false; onReview(it) }) { mapOpen = false }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CourseLessonIndex(slide: CoursePage.Slide, onOpen: (Int) -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val course = slide.course
    val steps = course.outline.steps()
    val completed = course.progress.completedSlides
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.course_lessons), Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge)
                val close = stringResource(R.string.course_lessons_close)
                IconButton(onClick = onClose, modifier = Modifier.semantics { contentDescription = close }) {
                    AlphaIcon(Glyph.Close)
                }
            }
        }
        itemsIndexed(course.outline.lessons, key = { _, lesson -> lesson.id }) { index, lesson ->
            val shown = lesson.id == slide.step.lessonId
            val first = steps.indexOfFirst { it.lessonId == lesson.id }
            // A reached lesson opens at its first slide. A later lesson has no slides yet.
            Surface(onClick = { onOpen(first) }, enabled = first in 0..completed, shape = MaterialTheme.shapes.medium,
                color = if (shown) colors.primaryContainer else colors.surfaceContainerLow,
                contentColor = if (shown) colors.onPrimaryContainer else colors.onSurface) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("${index + 1}. ${lesson.title}", style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(when {
                        steps.indexOfLast { it.lessonId == lesson.id } < completed -> R.string.course_lesson_completed
                        first <= completed -> R.string.course_lesson_current
                        else -> R.string.course_lesson_pending
                    }), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun CourseTutorPanel(session: CourseTutorSession, model: ShellViewModel?, lesson: String, modifier: Modifier) {
    val scroll = rememberLazyListState()
    val history = session.history
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(history) {
        if (history.isNotEmpty()) scroll.scrollToItem(history.lastIndex)
    }
    Column(modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AlphaIcon(Glyph.Chat)
            Text(stringResource(R.string.course_tutor_title), Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.titleLarge)
            val close = stringResource(R.string.course_tutor_close)
            IconButton(onClick = session::close, modifier = Modifier.semantics { contentDescription = close }) {
                AlphaIcon(Glyph.Close)
            }
        }
        Surface(shape = MaterialTheme.shapes.large, color = colors.secondaryContainer) {
            Text(stringResource(R.string.course_tutor_context, lesson), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge)
        }
        if (model == null) {
            Text(stringResource(R.string.course_tutor_unavailable))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(history) { exchange ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(Modifier.align(Alignment.End), shape = MaterialTheme.shapes.large, color = colors.secondaryContainer) {
                            Text(exchange.question.ifBlank { stringResource(R.string.course_tutor_attachment) },
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                        Surface(Modifier.align(Alignment.Start), shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
                            Text(exchange.answer, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite })
                        }
                    }
                }
            }
            val statusLabel = when (session.status) {
                CourseTutorStatus.WAITING -> R.string.course_tutor_waiting
                CourseTutorStatus.FAILED -> R.string.course_tutor_failed
                CourseTutorStatus.CANCELED -> R.string.course_tutor_canceled
                CourseTutorStatus.IDLE -> null
            }
            statusLabel?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            CourseComposer(model, session.composer, R.string.course_tutor_question)
        }
    }
}

@Composable
private fun SavedCourses(
    courses: List<CourseSnapshot>,
    onStartCourse: (() -> Unit)?,
    onPlay: (String) -> Unit,
    onRefine: ((String) -> Unit)?,
    onOpen: (String) -> Unit,
) {
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        if (onStartCourse != null) item { AlphaButton(onClick = onStartCourse) { Text(stringResource(R.string.course_new)) } }
        if (courses.isEmpty()) item {
            Text(stringResource(R.string.course_empty), Modifier.padding(vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(courses, key = { it.id }) { course -> CourseRow(course, onPlay, onRefine, onOpen) }
    }
}

/** A row of the list of the mini-apps: the badge, the topic with its progress, and the menu. */
@Composable
private fun CourseRow(course: CourseSnapshot, onPlay: (String) -> Unit, onRefine: ((String) -> Unit)?, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val progress = course.progress
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).clickable(role = Role.Button) { onOpen(course.id) }
        .heightIn(min = 76.dp).padding(start = 6.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.size(44.dp), shape = AlphaStyle.block, color = colors.surfaceContainerHighest) {
            Box(contentAlignment = Alignment.Center) { AlphaIcon(Glyph.Learn, Modifier.size(28.dp), color = colors.primary) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(course.setup.topic, style = MaterialTheme.typography.titleMedium.merge(RussianHyphenation))
            Text(stringResource(R.string.course_progress, progress.completedSlides, progress.totalSlides),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            LinearProgressIndicator(progress = { progress.completedSlides.toFloat() / progress.totalSlides },
                Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}, drawStopIndicator = {})
        }
        Box {
            GlyphButton(Glyph.MoreVertical, stringResource(R.string.course_options, course.setup.topic)) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(progress.openLabel)) }, onClick = { menu = false; onPlay(course.id) })
                if (onRefine != null) DropdownMenuItem(text = { Text(stringResource(R.string.course_refinement_open)) },
                    onClick = { menu = false; onRefine(course.id) })
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

private val CourseProgress.openLabel: Int get() = when {
    isComplete -> R.string.course_view_completion
    completedSlides > 0 -> R.string.course_resume
    else -> R.string.course_open
}

@Composable
private fun SavedOutline(
    course: CourseSnapshot,
    refinement: CourseOutlineRefinementHost?,
    model: ShellViewModel?,
    refining: Boolean,
    onRefining: (Boolean) -> Unit,
    onApplying: (Boolean) -> Unit,
    onApplied: (CourseSnapshot) -> Unit,
    onResume: () -> Unit,
    sourceAction: @Composable () -> Unit,
) {
    if (refining && refinement != null && model != null) {
        key(course.id, course.revision) {
            CourseOutlineRefinementPanel(course, refinement, model, onApplying, onApplied) { onRefining(false) }
        }
    } else LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val prepared = model?.courseWork?.get(course.id)
                if (prepared == null) CourseProgressText(course.progress)
                Text(course.setup.goal)
                Text(course.setup.level, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (model != null && prepared != null) CoursePreparationState(model, course, prepared, onResume)
                else AlphaButton(onClick = onResume, modifier = Modifier.fillMaxWidth()) { Text(stringResource(course.progress.openLabel)) }
                sourceAction()
                TextButton(onClick = { onRefining(true) }, enabled = refinement != null && model != null) {
                    Text(stringResource(R.string.course_refinement_open))
                }
                if (refinement == null || model == null) Text(stringResource(R.string.course_refinement_unavailable))
                Text(stringResource(R.string.course_outline), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
        }
        courseOutlineItems(course.outline)
    }
}

/** The lessons of a course of the store, with no goal of a slide: those tell the story ahead of the lesson. */
@Composable internal fun CourseLessonTitles(outline: CourseOutline) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val colors = MaterialTheme.colorScheme
    outline.lessons.forEachIndexed { index, lesson ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Surface(Modifier.size(28.dp), shape = AlphaStyle.pill, color = colors.primaryContainer, contentColor = colors.primary) {
                Box(contentAlignment = Alignment.Center) { Text("${index + 1}", style = AlphaStyle.label) }
            }
            Column(Modifier.weight(1f)) {
                Text(lesson.title, style = AlphaStyle.heading.merge(RussianHyphenation))
                if (lesson.summary.isNotEmpty()) Text(lesson.summary, style = AlphaStyle.small, color = colors.onSurfaceVariant)
            }
            Text(pluralStringResource(R.plurals.course_slides, lesson.slides.size, lesson.slides.size), style = AlphaStyle.small, color = colors.onSurfaceVariant)
        }
    }
}

/** Where the preparation of a course of the store stands, with its action. [open] plays the course. */
@Composable internal fun CoursePreparationState(model: ShellViewModel, course: CourseSnapshot, at: CoursePrepared, open: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val slides = pluralStringResource(R.plurals.course_slides, at.total, at.total)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        val progress = course.progress
        Text(when (at.state) {
            CoursePrepared.State.READY -> if (progress.completedSlides > 0) stringResource(R.string.course_progress, progress.completedSlides, progress.totalSlides)
                else stringResource(R.string.course_prepared, pluralStringResource(R.plurals.course_lesson_count, at.lessons, at.lessons), slides)
            CoursePrepared.State.RUNNING -> stringResource(R.string.course_preparing, at.lesson, at.lessons, at.ready, at.total)
            CoursePrepared.State.STOPPED -> stringResource(R.string.course_prepare_stopped, at.ready, at.total)
            CoursePrepared.State.FAILED -> stringResource(R.string.course_prepare_failed, at.ready, at.total)
        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = AlphaStyle.small, color = muted)
        if (at.state != CoursePrepared.State.READY) LinearProgressIndicator({ at.ready.toFloat() / at.total }, Modifier.fillMaxWidth(), drawStopIndicator = {})
        if (at.playable) AlphaButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (progress.completedSlides == 0) R.string.course_begin else progress.openLabel))
        }
        when (at.state) {
            CoursePrepared.State.READY -> Unit
            CoursePrepared.State.RUNNING -> TextButton({ model.stopCourse(course.id) }, Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.agent_stop)) }
            else -> TextButton({ model.prepareCourse(course.id) }, Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.course_prepare_again)) }
        }
    }
}

private fun LazyListScope.courseOutlineItems(outline: CourseOutline) {
    if (outline.stored) {
        item(key = "lessons") { CourseLessonTitles(outline) }
        return
    }
    outline.lessons.forEach { lesson ->
        item(key = "lesson:${lesson.id}") {
            Text(lesson.title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        }
        items(lesson.slides, key = { "slide:${it.id}" }) { Text(it.goal, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun CourseOutlineSourceAction(
    course: CourseSnapshot,
    presentation: CoursePresentation,
    sourcedHost: CourseSourcedSlideGenerationHost,
    plainHost: CourseSlideGenerationHost?,
    onPrepared: () -> Unit,
    onReload: () -> Unit,
) {
    var reach by remember(course.id, course.revision) { mutableStateOf<CoursePage.Unavailable?>(null) }
    var open by remember(course.id, course.revision) { mutableStateOf(false) }
    LaunchedEffect(presentation, course.id, course.revision) {
        reach = withContext(Dispatchers.IO) { presentation.unsavedReach(course) }
    }
    val pending = reach ?: return
    TextButton(onClick = { open = true }) { Text(stringResource(R.string.course_sourced_open)) }
    if (open) {
        CourseSourcedPreparationDialog(pending, presentation, sourcedHost, plainHost, onPrepared) {
            open = false
            onReload()
        }
    }
}

@Composable
private fun CourseSourcedPreparationDialog(
    pending: CoursePage.Unavailable,
    presentation: CoursePresentation,
    sourcedHost: CourseSourcedSlideGenerationHost,
    plainHost: CourseSlideGenerationHost?,
    onPrepared: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf(pending) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var waiting by remember { mutableStateOf<Int?>(null) }
    var stale by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun close() {
        job?.cancel()
        onDismiss()
    }

    fun prepare(sourced: Boolean) {
        if (waiting != null || stale) return
        val submitted = query.trim()
        val host = if (sourced) CourseSlideGenerationHost { sourcedHost.generate(it, submitted) } else plainHost ?: return
        val reached = target
        error = null
        waiting = if (sourced) R.string.course_sourced_waiting else R.string.course_generation_waiting
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { presentation.generateFromOutline(reached, host, sourced) }
                ensureActive()
                when (val saved = result.page) {
                    is CoursePage.Slide -> {
                        when {
                            result.reloaded -> {
                                stale = true
                                error = R.string.course_sourced_stale
                            }
                            sourced && saved.sources.isEmpty() -> {
                                stale = true
                                error = R.string.course_sourced_missing_attribution
                            }
                            else -> onPrepared()
                        }
                    }
                    else -> {
                        stale = result.reloaded || saved !is CoursePage.Unavailable || saved.generationRequest == null
                        if (!stale && saved is CoursePage.Unavailable) target = saved
                        error = when {
                            result.reloaded -> R.string.course_sourced_stale
                            result.searchIssue == CourseSourceSearchIssue.QUERY -> R.string.course_sourced_invalid_query
                            result.searchIssue == CourseSourceSearchIssue.UNAVAILABLE -> R.string.course_sourced_unavailable
                            result.searchIssue == CourseSourceSearchIssue.EMPTY -> R.string.course_sourced_empty
                            result.searchIssue == CourseSourceSearchIssue.FAILED -> R.string.course_sourced_failed
                            saved is CoursePage.Unavailable && saved.issue == CourseSlideIssue.GENERATION_INTERRUPTED ->
                                R.string.course_generation_interrupted
                            saved is CoursePage.Unavailable && saved.issue == CourseSlideIssue.GENERATION_BUSY ->
                                R.string.course_generation_busy
                            else -> R.string.course_slide_generation_failed
                        }
                    }
                }
            } finally {
                waiting = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = ::close,
        title = { CourseHeading(stringResource(R.string.course_sourced_open)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(pending.step.slide.goal)
                AlphaField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.course_sourced_query)) },
                    enabled = waiting == null && !stale,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                (waiting ?: error)?.let {
                    Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (waiting != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null && waiting == null && !stale && plainHost != null) {
                    TextButton(onClick = { prepare(sourced = false) }) { Text(stringResource(R.string.course_sourced_continue)) }
                }
            }
        },
        confirmButton = {
            AlphaButton(onClick = { prepare(sourced = true) }, enabled = query.isNotBlank() && waiting == null && !stale) {
                Text(stringResource(R.string.course_sourced_submit))
            }
        },
        dismissButton = { TextButton(onClick = ::close) { Text(stringResource(R.string.course_sourced_cancel)) } },
    )
}

/** The host owns consent and the revision-checked proposal and apply operations. */
internal class CourseOutlineRefinementHost(
    val propose: suspend (courseId: String, expectedRevision: Long, input: Draft) -> CourseOutlineRefinement,
    val apply: suspend (CourseOutlineRefinement) -> CourseSnapshot,
)

private enum class CourseRefinementWork(val waiting: Int, val failed: Int) {
    PROPOSE(R.string.course_refinement_waiting, R.string.course_refinement_request_failed),
    APPLY(R.string.course_refinement_saving, R.string.course_refinement_apply_failed),
}

@Composable
private fun CourseOutlineRefinementPanel(
    course: CourseSnapshot,
    host: CourseOutlineRefinementHost,
    model: ShellViewModel,
    onApplying: (Boolean) -> Unit,
    onApplied: (CourseSnapshot) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var proposal by remember { mutableStateOf<CourseOutlineRefinement?>(null) }
    var pending by remember { mutableStateOf<CourseRefinementWork?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun close() {
        if (pending == CourseRefinementWork.APPLY) return
        job?.cancel()
        onDismiss()
    }

    fun <T> run(work: CourseRefinementWork, operation: suspend () -> T, onSuccess: (T) -> Unit) {
        if (pending != null) return
        pending = work
        if (work == CourseRefinementWork.APPLY) onApplying(true)
        error = null
        job = scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { operation() }
            } catch (cancel: CancellationException) {
                if (isActive) error = work.failed
                throw cancel
            } catch (failure: CourseStoreException) {
                error = when (failure.reason) {
                    CourseRejection.STALE_REVISION, CourseRejection.COURSE_NOT_FOUND -> {
                        proposal = null
                        R.string.course_refinement_stale
                    }
                    CourseRejection.PROTECTED_PROGRESS -> R.string.course_refinement_protected
                    else -> work.failed
                }
                return@launch
            } catch (_: Exception) {
                error = work.failed
                return@launch
            } finally {
                pending = null
                if (work == CourseRefinementWork.APPLY) onApplying(false)
            }
            ensureActive()
            onSuccess(result)
        }
    }

    val composer = remember {
        lateinit var destination: ComposerState
        destination = ComposerState(4096, send = {
            val draft = destination.draft
            if (error != R.string.course_refinement_stale && (draft.text.isNotBlank() || draft.attachments.isNotEmpty())) {
                run(CourseRefinementWork.PROPOSE, {
                    host.propose(course.id, course.revision, draft.copy(text = draft.text.trim())).also {
                        check(it.courseId == course.id && it.expectedRevision == course.revision)
                    }
                }) {
                    proposal = it
                    destination.draft = Draft()
                }
            }
        }, cancel = {
            if (pending == CourseRefinementWork.PROPOSE) {
                job?.cancel()
                error = null
            }
        })
        destination
    }
    SideEffect { composer.busy = pending != null }
    DisposableEffect(composer) { onDispose { model.closeComposer(composer) } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val review = proposal
        CourseHeading(stringResource(if (review == null) R.string.course_refinement_open else R.string.course_refinement_review))
        error?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        pending?.let { work ->
            Text(stringResource(work.waiting), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            courseOutlineItems(review?.outline ?: course.outline)
        }
        Row {
            if (review != null) {
                AlphaButton(enabled = pending == null && !model.attachmentBusy, onClick = {
                    run(CourseRefinementWork.APPLY, {
                        host.apply(review).also { check(it.id == course.id) }
                    }) {
                        onDismiss()
                        onApplied(it)
                    }
                }) { Text(stringResource(R.string.course_refinement_apply)) }
            }
            TextButton(onClick = ::close, enabled = pending != CourseRefinementWork.APPLY) {
                Text(stringResource(R.string.course_refinement_cancel))
            }
        }
        if (review == null && error != R.string.course_refinement_stale) {
            CourseComposer(model, composer, R.string.course_refinement_instruction)
        }
    }
}

@Composable
private fun CourseSlidePlayer(
    slide: CoursePage.Slide,
    sceneHost: CourseSceneHost?,
    busy: Boolean,
    sceneCovered: Boolean,
    text: String,
    order: List<String>,
    onChoice: (String) -> Unit,
    onText: (String) -> Unit,
    onOrder: (List<String>) -> Unit,
    onSubmit: () -> Unit,
    onEditing: (Boolean) -> Unit,
    scroll: ScrollState,
    onShown: () -> Unit,
    nav: StageNav,
) {
    if (sceneHost == null) LaunchedEffect(Unit) { onShown() }
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalToolKeepsPage provides true) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val correct = slide.feedback?.correct
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val canvasHeight = maxHeight * 0.60f
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (sceneHost == null) ToolContent(ui = slide.ui, state = slide.state, enabled = false, embedded = true, event = { _, _ -> })
                    else CourseScene(sceneHost, !busy && !sceneCovered, canvasHeight, onShown, onEditing = onEditing)
                    slide.imageDefinition?.generatedImages?.singleOrNull()?.let {
                        com.alpha.assistant.images.GeneratedImageView(it)
                    }
                    slide.prompt?.let {
                        Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val selectedChoice = (slide.feedback?.answer as? CourseAnswer.Choice)?.optionId
                                CourseExerciseControls(it, !busy && correct != true, selectedChoice, text, order,
                                    onChoice, onText, onOrder, onSubmit)
                            }
                        }
                    }
                    if (correct != null) {
                        val message = if (correct) slide.prompt?.correctFeedback else slide.prompt?.wrongHint
                        val announcement = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        val success = AlphaStyle.colors(isSystemInDarkTheme()).success
                        // A wrong answer is quiet, as on the stage.
                        Surface(shape = MaterialTheme.shapes.medium, color = if (correct) success.soft else colors.surfaceVariant,
                            contentColor = if (correct) success.onSoft else colors.onSurfaceVariant) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(if (correct) R.string.course_answer_correct else R.string.course_answer_wrong),
                                    if (message == null) announcement else Modifier)
                                if (message != null) Text(message, announcement)
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { StageBottom(nav) }
        }
    } }
}

@Composable
private fun CourseScene(
    host: CourseSceneHost, enabled: Boolean, canvasHeight: Dp, onShown: () -> Unit, onEditing: (Boolean) -> Unit, stage: Boolean = false,
) {
    var snapshot by remember(host) { mutableStateOf<ArtifactSnapshot?>(null) }
    val scope = rememberCoroutineScope()
    val open = snapshot != null
    LaunchedEffect(host, open) { if (open) onShown() }
    DisposableEffect(host) {
        onDispose { host.dispose() }
    }
    NativeToolSurface(host.initial, host.spec, true, if (stage) drawingHeight() else canvasHeight, host, covered = !enabled, replay = stage, opening = {
        if (stage) StageSlots("", null) else Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Resonance(Modifier.size(32.dp), ResonanceState.Working, ResonanceContext.Learning)
            Text(stringResource(R.string.res_opening_lesson), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }, content = {
        val accepted = snapshot ?: return@NativeToolSurface
        val record = accepted.tool
        fun send(action: String, value: Any?) {
            scope.launch {
                try {
                    snapshot = host.event(JSONObject().put("type", "action").put("actionId", action)
                        .put("value", value ?: JSONObject.NULL))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // The shared surface driver observes the stopped session and offers recovery.
                }
            }
        }
        val content: @Composable (String, String) -> Unit = { ui, state -> ToolContent(ui, state, enabled, embedded = true, courseSceneLayout = !stage,
            background = if (stage) Color.Transparent else MaterialTheme.colorScheme.surface,
            liveInput = NativeLiveInput.automatic(host, accepted, enabled),
            onLiveInputState = { unfinished, _ -> onEditing(unfinished) }) { action, value -> send(action, value) } }
        if (stage) StageScene(record.ui, record.state, enabled, press = { send(it, null) }) { content(it, record.state) } else content(record.ui, record.state)
    }) { snapshot = it }
}

/** The nearest earlier slide of the same lesson with a picture, or null. */
private fun CoursePresentation.pictureBefore(slide: CoursePage.Slide): CoursePage.Slide? {
    val steps = slide.course.outline.steps()
    return (slide.number - 2 downTo 0).asSequence().takeWhile { steps[it].lessonId == slide.step.lessonId }
        .firstNotNullOfOrNull { at -> review(slide.course.id, at)?.takeIf { it.pictured } }
}

/** The picture of [slide] alone, with no words and no controls. It takes no touch and saves nothing. */
@Composable
private fun StagePicture(slide: CoursePage.Slide, controller: CourseController, covered: Boolean) {
    val image = slide.imageDefinition?.generatedImages?.singleOrNull()
    if (image != null) StagePrint(image)
    else if (slide.scene == null) StageSign(slide)
    else {
        val host = remember(slide.course.id, slide.step.slide.id) { controller.sceneHost(slide) }
        var snapshot by remember(host) { mutableStateOf<ArtifactSnapshot?>(null) }
        DisposableEffect(host) { onDispose { host.dispose() } }
        NativeToolSurface(host.initial, host.spec, true, drawingHeight(), host, covered = covered, input = false, opening = { StageWait() }, content = {
            snapshot?.tool?.let { StageCanvas(remember(it.ui, it.state) { StageParts(JSONObject(it.ui), JSONObject(it.state)) }, it.state, true) }
        }) { snapshot = it }
    }
}

/** The learner can go on from this slide: it asks nothing, or its answer is right. */
private val CoursePage.Slide.passed: Boolean get() = prompt == null || feedback?.correct == true

/** A line about something that did not work, with its [action]. It reads over a picture and on a page. */
@Composable
private fun CourseNotice(text: String, modifier: Modifier = Modifier, action: Int? = null, onAction: () -> Unit = {}) {
    Surface(modifier.fillMaxWidth(), shape = AlphaStyle.block, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = AlphaStyle.label)
            if (action != null) TextButton(onClick = onAction) { Text(stringResource(action)) }
        }
    }
}

@Composable
private fun CourseExerciseControls(
    prompt: CourseExercisePrompt,
    enabled: Boolean,
    selectedChoice: String?,
    text: String,
    order: List<String>,
    onChoice: (String) -> Unit,
    onText: (String) -> Unit,
    onOrder: (List<String>) -> Unit,
    onSubmit: () -> Unit,
) {
    CourseHeading(prompt.question)
    when (prompt.kind) {
        CourseSlideKind.CHOICE -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                prompt.options.forEach { option ->
                    val chosen = selectedChoice == option.id
                    val colors = MaterialTheme.colorScheme
                    Surface(shape = MaterialTheme.shapes.medium,
                        color = if (chosen) colors.primaryContainer else colors.surface,
                        contentColor = if (chosen) colors.onPrimaryContainer else colors.onSurface) {
                        Text(option.label, Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(enabled = enabled, role = Role.Button) { onChoice(option.id) }
                            .semantics { if (chosen) selected = true }
                            .wrapContentHeight().padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
            }
            return
        }
        CourseSlideKind.FILL_IN -> {
            AlphaField(value = text, onValueChange = { onText(it.take(4096)) }, enabled = enabled,
                label = { Text(stringResource(R.string.course_answer_label)) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
        }
        CourseSlideKind.ORDER -> {
            Text(stringResource(R.string.course_order_instructions))
            val options = prompt.options.associateBy { it.id }
            val selected = order.filter(options::containsKey)
            selected.forEachIndexed { index, id ->
                Text(stringResource(R.string.course_order_position, index + 1, options.getValue(id).label), Modifier.padding(8.dp))
            }
            prompt.options.filterNot { it.id in selected }.forEach { option ->
                TextButton(onClick = { onOrder(selected + option.id) }, enabled = enabled) { Text(option.label) }
            }
            if (selected.isNotEmpty()) {
                TextButton(onClick = { onOrder(emptyList()) }, enabled = enabled) { Text(stringResource(R.string.course_order_reset)) }
            }
        }
        else -> error("The slide does not accept an answer.")
    }
    AlphaButton(onClick = onSubmit, enabled = enabled && prompt.answerFor(text, order) != null, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.course_check))
    }
}

private fun CourseExercisePrompt.answerFor(text: String, order: List<String>): CourseAnswer? = when (kind) {
    CourseSlideKind.FILL_IN -> text.takeIf(String::isNotBlank)?.let { CourseAnswer.FillIn(it) }
    CourseSlideKind.ORDER -> order.filter { id -> options.any { it.id == id } }
        .takeIf { it.size == options.size }?.let { CourseAnswer.Order(it) }
    else -> error("The slide does not accept a draft.")
}

@Composable
private fun CourseRecovery(message: Int, onReload: () -> Unit) {
    Text(stringResource(message))
    TextButton(onClick = onReload) { Text(stringResource(R.string.course_reload)) }
}

private val CoursePage.Unavailable.generationReach: String
    get() = "${course.outlineRevision}:${step.slide.id}"

@Composable
private fun CourseGenerationPage(
    page: CoursePage.Unavailable,
    hostAvailable: Boolean,
    onRetry: () -> Unit,
    onReload: () -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CourseProgressText(page.course.progress)
        Text(page.step.slide.goal)
        val message = when {
            page.issue == CourseSlideIssue.INVALID ->
                if (page.answered) R.string.course_slide_invalid_answered else R.string.course_slide_invalid
            page.generationRequest != null && !hostAvailable -> R.string.course_generation_unavailable
            page.issue == CourseSlideIssue.GENERATION_FAILED -> R.string.course_slide_generation_failed
            page.issue == CourseSlideIssue.GENERATION_INTERRUPTED -> R.string.course_generation_interrupted
            page.issue == CourseSlideIssue.GENERATION_BUSY -> R.string.course_generation_busy
            else -> R.string.course_slide_missing
        }
        Text(stringResource(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        when {
            hostAvailable && page.generationRequest != null -> {
                AlphaButton(onClick = onRetry) {
                    Text(stringResource(if (page.issue == CourseSlideIssue.INVALID) R.string.course_slide_rebuild
                        else R.string.course_generation_retry))
                }
            }
            else -> TextButton(onClick = onReload) { Text(stringResource(R.string.course_reload)) }
        }
    }
}

@Composable
private fun CourseProgressText(progress: CourseProgress) {
    Text(stringResource(R.string.course_progress, progress.completedSlides, progress.totalSlides))
}

@Composable
private fun CourseHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

/** The host receives a request only after the learner selects the send action. */
internal fun interface CourseTutorHost {
    suspend fun answer(request: CourseTutorRequest): String
}

/** The host uses the course ID, revision, and slide ID only for local validation. */
internal data class CourseTutorRequest(
    val courseId: String,
    val expectedRevision: Long,
    val slideId: String,
    val question: String,
    val slide: CourseTutorSlide,
    val earlierAnswers: List<CourseTutorAnswer>,
    val history: List<CourseTutorExchange>,
    val attachments: List<Attachment> = emptyList(),
)

internal data class CourseTutorSlide(
    val topic: String,
    val lessonTitle: String,
    val number: Int,
    val goal: String,
    val text: List<String>,
    val exercise: CourseExercisePrompt?,
    val adaptationNote: String?,
    val sources: List<CourseSourceReference>,
)

internal data class CourseTutorAnswer(val slideGoal: String, val answer: CourseAnswer, val correct: Boolean)

internal data class CourseTutorExchange(val question: String, val answer: String)

private enum class CourseTutorStatus { IDLE, WAITING, FAILED, CANCELED }

private class CourseTutorSession(
    private val scope: CoroutineScope,
    private val model: ShellViewModel?,
    private val answer: suspend (Draft, List<CourseTutorExchange>) -> String,
) {
    var open by mutableStateOf(false)
        private set
    val composer = ComposerState(2000, ::send, ::cancel).apply { active = false }
    var history by mutableStateOf(emptyList<CourseTutorExchange>())
        private set
    var status by mutableStateOf(CourseTutorStatus.IDLE)
        private set

    private var request: Job? = null

    fun show() {
        composer.active = true
        open = true
    }

    fun close() {
        cancel()
        if (model != null) model.closeComposer(composer) else composer.deactivate()
        open = false
    }

    private fun send() {
        val draft = composer.draft
        val question = draft.text.trim()
        if (!open || composer.busy || question.isEmpty() && draft.attachments.isEmpty()) return
        val earlier = history
        status = CourseTutorStatus.WAITING
        composer.busy = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val reply = answer(draft.copy(text = question), earlier).trim()
                ensureActive()
                check(reply.isNotEmpty())
                history = (earlier + CourseTutorExchange(question, reply.take(8000))).takeLast(12)
                composer.draft = Draft()
                status = CourseTutorStatus.IDLE
            } catch (cancel: CancellationException) {
                if (isActive) status = CourseTutorStatus.CANCELED
                throw cancel
            } catch (_: Exception) {
                ensureActive()
                status = CourseTutorStatus.FAILED
            } finally {
                if (request === coroutineContext[Job]) {
                    request = null
                    composer.busy = false
                }
            }
        }
        request = job
        job.start()
    }

    private fun cancel() {
        val job = request ?: return
        request = null
        job.cancel()
        composer.busy = false
        status = CourseTutorStatus.CANCELED
    }
}

private fun CourseStore.tutorRequest(
    slide: CoursePage.Slide,
    draft: Draft,
    history: List<CourseTutorExchange>,
): CourseTutorRequest {
    val course = slide.course
    check(course(course.id)?.revision == course.revision)
    val reached = course.outline.steps().take(slide.number).associateBy { it.slide.id }
    val answers = ArrayDeque<CourseTutorAnswer>()
    for (attempt in answerAttempts(course.id)) {
        val step = reached[attempt.slideId] ?: continue
        if (answers.size == 20) answers.removeFirst()
        answers.addLast(CourseTutorAnswer(step.slide.goal, attempt.answer, attempt.correct))
    }
    check(course(course.id)?.revision == course.revision)
    return CourseTutorRequest(
        courseId = course.id,
        expectedRevision = course.revision,
        slideId = slide.step.slide.id,
        question = draft.text,
        slide = CourseTutorSlide(course.setup.topic, slide.step.lessonTitle, slide.number, slide.step.slide.goal,
            slide.tutorText(), slide.prompt, slide.adaptationNote, slide.sources),
        earlierAnswers = answers.toList(),
        history = history,
        attachments = draft.attachments,
    )
}

private fun CoursePage.Slide.tutorText(): List<String> = buildList {
    val values = JSONObject(state)
    fun visit(node: JSONObject) {
        if (!ToolUiCatalog.visible(node, values)) return
        when (node.getString("type")) {
            "text", "metric", "badge" -> add(ToolUiCatalog.display(node, values))
            "pager", "routeStack", "transition", "dialog", "bottomSheet" -> return
        }
        node.optJSONArray("children")?.let { children ->
            repeat(children.length()) { visit(children.getJSONObject(it)) }
        }
    }
    visit(JSONObject(ui))
}
