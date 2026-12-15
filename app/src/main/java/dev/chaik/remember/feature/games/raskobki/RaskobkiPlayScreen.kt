package dev.chaik.remember.feature.games.raskobki

import dev.chaik.remember.core.raskobki.RaskobkiAchievementRun

import dev.chaik.remember.core.ui.components.SPOILER_PLACEHOLDER
import dev.chaik.remember.core.ui.components.spoiler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.settings.RaskobkiTimerMode
import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.withAnnotation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiGrade
import dev.chaik.remember.core.raskobki.RaskobkiLoad
import dev.chaik.remember.core.raskobki.RaskobkiNode
import dev.chaik.remember.core.raskobki.RaskobkiPart
import dev.chaik.remember.core.raskobki.RaskobkiPuzzle
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import dev.chaik.remember.core.raskobki.RaskobkiState
import dev.chaik.remember.core.raskobki.RaskobkiText
import dev.chaik.remember.core.raskobki.attemptKey
import dev.chaik.remember.feature.games.GameBanner
import dev.chaik.remember.core.raskobki.isValidAnswer
import dev.chaik.remember.core.raskobki.normalizeAnswer
import dev.chaik.remember.core.ui.LocalTabVisible
import dev.chaik.remember.core.ui.components.ScreenScaffold
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data class RaskobkiPlayRoute(val day: String? = null, val releaseId: String? = null, val secret: Boolean = false) : NavKey

private const val MAX_ATTEMPTS = 32

/** Выпуск конкретного дня: игра или, если он уже закрыт, результат. */
@Composable
fun RaskobkiPlayScreen(route: RaskobkiPlayRoute, onBack: () -> Unit, onOpenProfile: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val day = remember(route) { route.day?.let(LocalDate::parse) }
    val id = route.releaseId ?: "$day-q1"
    val repository = context.appContainer.raskobki
    val metrics = context.appContainer.raskobkiMetrics
    val consent by metrics.consent.collectAsState()
    if (consent == null) {
        // Спрашиваем один раз, до начала игры
        RaskobkiConsentScreen(metrics, onBack, modifier)
        return
    }
    // Пока неизвестно, решён ли выпуск, игру не начинаем: таймер и события ушли бы на сервер
    val ready by repository.ready.collectAsState()
    LaunchedEffect(ready) {
        if (!ready) runCatching { repository.sync() }
    }
    if (!ready) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface)
        }
        return
    }
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<RaskobkiLoad?>(null) }
    val account by repository.account.collectAsState()
    LaunchedEffect(route, attempt, account?.uid) {
        load = null
        load = repository.loadRelease(id, day, route.secret)
    }

    when (val current = load) {
        is RaskobkiLoad.Ready -> RaskobkiGame(current.puzzle, repository, onBack, onOpenProfile, modifier)
        RaskobkiLoad.Failed, RaskobkiLoad.OnlyOnSite, RaskobkiLoad.WebsiteMode -> ScreenScaffold(
            title = stringResource(R.string.game_raskobki),
            styledTitle = raskobkiTitle(stringResource(R.string.game_raskobki), raskobkiBracketColor()),
            modifier = modifier,
            onBack = onBack,
        ) { padding ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            ) {
                if (current != RaskobkiLoad.WebsiteMode) {
                    Text(stringResource(R.string.game_raskobki_error))
                    Button(onClick = { attempt++ }) { Text(stringResource(R.string.game_raskobki_retry)) }
                }
                repository.websiteFor(id, day, route.secret)?.let { url ->
                    TextButton(onClick = { openRaskobkiLink(context, url) }) { Text(stringResource(R.string.raskobki_open_website)) }
                }
            }
        }
        else -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun RaskobkiGame(
    puzzle: RaskobkiPuzzle,
    repository: RaskobkiRepository,
    onBack: () -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier,
) {
    val states by repository.progress.collectAsStateWithLifecycle()
    val releaseStates by repository.releaseProgress.collectAsStateWithLifecycle()
    val pendingReleases by repository.pendingReleases.collectAsStateWithLifecycle()
    val current = (if (puzzle.puzzleId == "${puzzle.day}-q1") states[puzzle.day] else releaseStates[puzzle.puzzleId])
        ?: RaskobkiState()
    var help by remember { mutableStateOf(false) }
    var revealFailure by remember(puzzle.puzzleId) { mutableStateOf<Any?>(null) }
    val metrics = LocalContext.current.appContainer.raskobkiMetrics
    LaunchedEffect(puzzle.puzzleId) {
        if (!current.c) metrics.opened(puzzle)
    }
    val account by repository.account.collectAsStateWithLifecycle()
    val session = remember(account) { repository.session() }
    var achievementRun by remember(puzzle.puzzleId, session) { mutableStateOf(RaskobkiAchievementRun(puzzle, current, current.e * 1000)) }
    var pausedAt by remember(puzzle.puzzleId, session) { mutableStateOf(0L) }
    var simulated by remember { mutableStateOf<RaskobkiAwardNotice?>(null) }
    LaunchedEffect(puzzle.puzzleId, session, current.s) {
        repository.restoreSolvedAnswers(session, puzzle, current.s, current.x)
    }

    // Время идёт, только пока на экране открыта эта вкладка и не открыта справка
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.CREATED)
    val running = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && LocalTabVisible.current && !current.c && !help
    var elapsed by remember(puzzle.puzzleId, session) { mutableDoubleStateOf(current.e.toDouble()) }
    LaunchedEffect(session, current.c) {
        if (current.c) repository.achievements.refresh(session, releaseId = puzzle.puzzleId)
    }
    LaunchedEffect(session, running) {
        if (!running) return@LaunchedEffect
        if (pausedAt > 0 && SystemClock.elapsedRealtime() - pausedAt >= 2 * 60 * 60_000L) {
            achievementRun = RaskobkiAchievementRun(puzzle, current, (elapsed * 1000).toLong())
        }
        var last = SystemClock.elapsedRealtime()
        var saved = last
        try {
            while (true) {
                delay(500)
                val now = SystemClock.elapsedRealtime()
                elapsed += (now - last) / 1000.0
                last = now
                if (now - saved >= 5_000) {
                    saved = now
                    val latest = repository.stateFor(puzzle) ?: RaskobkiState()
                    elapsed = maxOf(elapsed, latest.e.toDouble())
                    repository.save(session, puzzle, latest.copy(e = elapsed.toLong()))
                }
            }
        } finally {
            val latest = repository.stateFor(puzzle) ?: RaskobkiState()
            if (!latest.c) {
                pausedAt = SystemClock.elapsedRealtime()
                repository.achievements.stayActive(session, puzzle.puzzleId, achievementRun)
                if (repository.save(session, puzzle, latest.copy(e = maxOf(latest.e, elapsed.toLong())))) {
                    repository.push(session)
                }
            }
        }
    }

    ScreenScaffold(
        title = stringResource(if (current.c) R.string.raskobki_result_title else R.string.raskobki_play_title),
        modifier = modifier,
        onBack = onBack,
        actions = {
            RaskobkiAwardDebugButton(
                onSimulate = { simulated = RaskobkiAwardNotice() },
                onSimulateNewReleases = repository::simulateNewReleases,
            )
            RaskobkiHelpAndProfile(account, onHelp = { help = true }, onProfile = onOpenProfile)
        },
    ) { padding ->
        if (current.c) {
            RaskobkiResult(puzzle, current, repository, session, puzzle.puzzleId in pendingReleases, Modifier.padding(padding))
        } else {
            Box(Modifier.fillMaxSize()) {
                RaskobkiField(puzzle, current, elapsed, repository, session, achievementRun, padding) {
                    revealFailure = Any()
                }
                GameBanner(
                    event = revealFailure,
                    onDismiss = { revealFailure = null },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = padding.calculateTopPadding() + 8.dp)
                        .padding(horizontal = 16.dp),
                ) {
                    Text(
                        stringResource(R.string.raskobki_reveal_failed),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
    RaskobkiAwardNotifications(repository, session, simulated)
    if (help) RaskobkiTutorial(
        onDismiss = { help = false },
        onCompleted = { repository.recordAchievements(session, facts = setOf("tutorial")) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RaskobkiField(
    puzzle: RaskobkiPuzzle,
    state: RaskobkiState,
    elapsed: Double,
    repository: RaskobkiRepository,
    session: RaskobkiRepository.Session,
    achievementRun: RaskobkiAchievementRun,
    padding: PaddingValues,
    onRevealFailure: () -> Unit,
) {
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var message by remember { mutableStateOf<Int?>(null) }
    var hintNode by remember { mutableStateOf<RaskobkiNode?>(null) }
    var revealing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val metrics = LocalContext.current.appContainer.raskobkiMetrics
    val elapsedMs = (elapsed * 1000).toLong()

    fun recordActivity(previous: RaskobkiState) {
        repository.achievements.recordActivity(
            session, puzzle.puzzleId, achievementRun,
            previous.s.isNotEmpty() || previous.w > 0 || previous.h.isNotEmpty() || previous.rv.isNotEmpty(),
        )
    }

    fun solve(node: RaskobkiNode, answer: String, revealed: Boolean) {
        val latest = repository.stateFor(puzzle) ?: state
        if (latest.c || node.id in latest.s) return
        val solved = latest.s + node.id
        val done = puzzle.nodes().all { it.id in solved }
        val updated = latest.copy(
            s = solved,
            rv = if (revealed) latest.rv + node.id else latest.rv,
            x = latest.x + (node.id to answer),
            e = maxOf(latest.e, elapsed.toLong()),
            c = done,
            completedAt = if (done) System.currentTimeMillis() else null,
        )
        if (!repository.save(session, puzzle, updated)) return
        recordActivity(latest)
        val facts = if (revealed) {
            achievementRun.mistakeOrHint(elapsedMs)
            achievementRun.observeReady(updated, elapsedMs)
            emptySet()
        } else achievementRun.solved(node, updated, elapsedMs)
        repository.recordAchievements(
            session, puzzle.puzzleId, facts, activity = true,
            evidence = achievementRun.returnEvidence.takeIf { done },
        )
        metrics.progress(puzzle, node.id)
        if (done) {
            repository.push(session)
            metrics.completed(puzzle, updated)
        }
    }

    // Как на сайте: неподошедшее слово выделено, его стирает одно нажатие
    fun selectInput() {
        input = input.copy(selection = TextRange(0, input.text.length))
    }

    fun submit() {
        val raw = input.text.trim()
        if (raw.isEmpty()) return
        if (!isValidAnswer(raw, puzzle.schemaVersion)) {
            message = R.string.raskobki_cyrillic
            selectInput()
            return
        }
        val latest = repository.stateFor(puzzle) ?: state
        if (latest.c) return
        val node = puzzle.match(raw, latest.s)
        if (node != null) {
            solve(node, puzzle.displayAnswer(node, raw), revealed = false)
            repository.answerAccepted(session, puzzle, node, raw)
            input = TextFieldValue()
            message = null
            return
        }
        val key = attemptKey(normalizeAnswer(raw, puzzle.schemaVersion))
        if (key in latest.a) {
            message = R.string.raskobki_already_tried
            selectInput()
            return
        }
        if (repository.save(session, puzzle, latest.copy(a = (latest.a + key).takeLast(MAX_ATTEMPTS), w = latest.w + 1, e = elapsed.toLong()))) {
            recordActivity(latest)
            achievementRun.mistakeOrHint(elapsedMs)
            repository.recordAchievements(session, puzzle.puzzleId, activity = true)
        }
        message = R.string.raskobki_wrong
        selectInput()
        scope.launch {
            delay(2_500)
            message = null
        }
    }

    // С клавиатурой островка нет: поле поджимается только над клавиатурой
    val keyboard = WindowInsets.isImeVisible
    Column(
        Modifier
            .fillMaxSize()
            .padding(top = padding.calculateTopPadding())
            .then(if (keyboard) Modifier.imePadding() else Modifier.padding(bottom = padding.calculateBottomPadding())),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            puzzle.partnership?.let { RaskobkiPartnerDetails(it) }
            val nodes = remember(puzzle) { puzzle.nodes() }
            val solvedCount = nodes.count { it.id in state.s }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RaskobkiKicker(stringResource(R.string.raskobki_fragments, solvedCount, nodes.size), Modifier.weight(1f))
                if (LocalAppSettings.current.raskobkiTimer == RaskobkiTimerMode.ALWAYS) {
                    Text(
                        raskobkiTime(elapsed.toLong()),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainerLow, RoundedCornerShape(20.dp))
                    .padding(16.dp),
            ) {
                RaskobkiPuzzleText(puzzle, state, lineHeight = 29.sp) {
                    repository.recordAchievements(session, puzzle.puzzleId, setOf("open"))
                    hintNode = it
                }
            }
            Text(
                stringResource(R.string.raskobki_instruction),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            // Уже решённые скобки — внизу, последние сверху: видно, что открыто и чем
            if (state.s.isNotEmpty()) {
                val byId = remember(puzzle) { puzzle.nodes().associateBy { it.id } }
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainerLow, RoundedCornerShape(20.dp))
                        .padding(16.dp),
                ) {
                    RaskobkiKicker(stringResource(R.string.raskobki_solved_title, state.s.size))
                    state.s.asReversed().forEach { id ->
                        val node = byId[id] ?: return@forEach
                        SolvedFragment(node, state, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        message?.let {
            Text(
                stringResource(it),
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            OutlinedTextField(
                value = input,
                // Любые символы: в ответах бывают и числа
                onValueChange = { input = it },
                placeholder = { Text(stringResource(R.string.raskobki_answer_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(onClick = ::submit) {
                Icon(Icons.AutoMirrored.Outlined.Send, stringResource(R.string.raskobki_insert))
            }
        }
    }

    hintNode?.let { node ->
        val peeked = node.id in state.h
        AlertDialog(
            onDismissRequest = { hintNode = null },
            title = { Text(stringResource(if (peeked) R.string.raskobki_reveal_title else R.string.raskobki_hint_title)) },
            text = {
                Text(
                    if (peeked) stringResource(R.string.raskobki_reveal_text, node.firstLetter)
                    else stringResource(R.string.raskobki_hint_peek),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !revealing,
                    onClick = {
                        if (!peeked) {
                            val latest = repository.stateFor(puzzle) ?: state
                            if (!latest.c && node.id !in latest.s && node.id !in latest.h &&
                                repository.save(session, puzzle, latest.copy(h = latest.h + node.id, e = elapsed.toLong()))
                            ) {
                                recordActivity(latest)
                                achievementRun.mistakeOrHint(elapsedMs)
                                repository.recordAchievements(session, puzzle.puzzleId, activity = true)
                            }
                            hintNode = null
                        } else {
                            revealing = true
                            scope.launch {
                                val answer = repository.reveal(session, puzzle, node.id, state.s)
                                revealing = false
                                hintNode = null
                                // Без ответа показать нечего: штрафа нет
                                if (answer == null) onRevealFailure()
                                else solve(node, answer, revealed = true)
                            }
                        }
                    },
                ) { Text(stringResource(if (peeked) R.string.raskobki_reveal_confirm else R.string.raskobki_hint_confirm)) }
            },
            dismissButton = { TextButton(onClick = { hintNode = null }) { Text(stringResource(R.string.editor_close)) } },
        )
    }
}

private const val READY_TAG = "ready"

/**
 * Текст выпуска: короткое нажатие открывает помощь по доступной скобке, долгое выделяет текст.
 * Ссылки тут не подходят: они забирают долгое нажатие и срабатывают вместо выделения.
 */
@Composable
internal fun RaskobkiPuzzleText(puzzle: RaskobkiPuzzle, state: RaskobkiState, lineHeight: TextUnit, onReady: (RaskobkiNode) -> Unit) {
    val accent = raskobkiBracketColor()
    val solved = raskobkiAnswerColor()
    val locked = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.83f)
    // Таймер перерисовывает экран каждую секунду: текст не должен пересобираться, иначе слетит выделение
    val text = remember(puzzle, state, accent, solved, locked) { puzzleText(puzzle.root, state, accent, locked, solved) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val currentOnReady by rememberUpdatedState(onReady)
    SelectionContainer {
        Text(
            text,
            fontSize = 18.sp,
            lineHeight = lineHeight,
            onTextLayout = { layout = it },
            modifier = Modifier.pointerInput(text) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                        ?: return@awaitEachGesture
                    val id = layout?.readyAt(text, up.position) ?: return@awaitEachGesture
                    puzzle.nodes().firstOrNull { it.id == id }?.let { currentOnReady(it) }
                }
            },
        )
    }
}

/** Скобка под пальцем; пустое место справа от строки скобкой не считается. */
private fun TextLayoutResult.readyAt(text: AnnotatedString, position: Offset): String? {
    val line = getLineForVerticalPosition(position.y)
    if (position.x < getLineLeft(line) || position.x > getLineRight(line)) return null
    val offset = getOffsetForPosition(position)
    return text.getStringAnnotations(READY_TAG, offset, offset).firstOrNull()?.item
}

/** Текст со скобками: доступные выделены и размечены, решённые заменены ответом. */
internal fun puzzleText(
    parts: List<RaskobkiPart>,
    state: RaskobkiState,
    accent: Color,
    locked: Color,
    solved: Color,
): AnnotatedString {
    val bracket = SpanStyle(color = accent, fontWeight = FontWeight.Bold)
    val lockedStyle = SpanStyle(color = locked)
    val solvedStyle = SpanStyle(color = solved, fontWeight = FontWeight.Bold)
    // Первая буква в цвете скобок, на мягкой подложке
    val peek = SpanStyle(color = accent, background = accent.copy(alpha = 0.16f), fontWeight = FontWeight.ExtraBold)

    fun AnnotatedString.Builder.append(items: List<RaskobkiPart>) {
        items.forEach { part ->
            when (part) {
                is RaskobkiText -> append(part.text)
                is RaskobkiNode -> when {
                    part.id in state.s -> withStyle(solvedStyle) { append(state.x[part.id] ?: "…") }
                    part.children.all { it.id in state.s } -> withAnnotation(READY_TAG, part.id) {
                        withStyle(bracket) {
                            append("[")
                            if (part.id in state.h) withStyle(peek) { append(" ${part.firstLetter} ") }
                            append(part.parts)
                            append("]")
                        }
                    }
                    else -> withStyle(lockedStyle) {
                        withStyle(bracket) { append("[") }
                        if (part.id in state.h) withStyle(peek) { append(" ${part.firstLetter} ") }
                        append(part.parts)
                        withStyle(bracket) { append("]") }
                    }
                }
            }
        }
    }
    return buildAnnotatedString { append(parts) }
}

/**
 * Пройденный выпуск, как на сайте: находка, сохранность, счёт и все фрагменты. Если результаты
 * скрыты в настройках, цифры размыты, а вместо оценки — спокойное поздравление; нажатие их показывает.
 */
@Composable
private fun RaskobkiResult(
    puzzle: RaskobkiPuzzle,
    state: RaskobkiState,
    repository: RaskobkiRepository,
    session: RaskobkiRepository.Session,
    pending: Boolean,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val settings = LocalAppSettings.current
    val grade = RaskobkiGrade.of(state.score)
    var revealed by rememberSaveable(puzzle.puzzleId) { mutableStateOf(false) }
    val hidden = !settings.raskobkiResults && !revealed
    val shape = RoundedCornerShape(20.dp)
    val card = Modifier.fillMaxWidth().shadow(4.dp, shape).background(colors.surfaceContainerLow, shape)
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        puzzle.partnership?.let { RaskobkiPartnerDetails(it, centered = true) }
        if (pending) RaskobkiPendingSync()
        RaskobkiResultAwards(repository, session, puzzle.puzzleId)
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = card.padding(16.dp),
        ) {
            RaskobkiKicker(stringResource(R.string.raskobki_fact))
            Text(puzzle.fact, fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium)
            puzzle.sourceUrl?.let { url ->
                TextButton(onClick = {
                    context.appContainer.appLock.allowExternal()
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                }) { Text(stringResource(R.string.raskobki_source) + " ↗") }
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = card
                .then(if (hidden) Modifier.clickable(onClickLabel = stringResource(R.string.raskobki_results_show)) { revealed = true } else Modifier)
                .padding(16.dp),
        ) {
            Text(
                if (hidden) "000" else grade.roman,
                fontWeight = FontWeight.Bold,
                fontSize = 40.sp,
                color = colors.onSurface,
                style = if (hidden) LocalTextStyle.current.copy(textGeometricTransform = TextGeometricTransform(scaleX = 0.8f))
                    else LocalTextStyle.current,
                modifier = Modifier.spoiler(hidden),
            )
            if (hidden) {
                Text(stringResource(R.string.raskobki_results_neutral), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.raskobki_results_neutral_note), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(grade.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(grade.note, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            ResultRow(stringResource(R.string.raskobki_score), state.score.toString(), hidden)
            if (settings.raskobkiTimer != RaskobkiTimerMode.HIDDEN) {
                ResultRow(stringResource(R.string.raskobki_time), raskobkiTime(state.e), hidden)
            }
            ResultRow(stringResource(R.string.raskobki_mistakes), state.w.toString(), hidden)
            ResultRow(stringResource(R.string.raskobki_peeks), state.h.size.toString(), hidden)
            ResultRow(stringResource(R.string.raskobki_reveals), state.rv.size.toString(), hidden)
        }
        Button(enabled = !sharing, modifier = Modifier.fillMaxWidth(), onClick = {
            repository.recordAchievements(session, puzzle.puzzleId, setOf("share"))
            sharing = true
            shareError = false
            scope.launch {
                try {
                    shareRaskobkiResult(context, session, puzzle, state)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Exception) {
                    shareError = true
                } finally {
                    sharing = false
                }
            }
        }) {
            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.raskobki_share_result))
        }
        if (shareError) Text(stringResource(R.string.raskobki_share_error), color = colors.error)
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = card.padding(16.dp),
        ) {
            RaskobkiKicker(stringResource(R.string.raskobki_fragments_title))
            puzzle.nodes().forEachIndexed { index, node ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("%02d".format(index + 1), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    SolvedFragment(node, state, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Решённая скобка: подсказка и ответ слева, справа — пометки подсказок цветом активных скобок:
 * «А» — была открыта первая буква, «★» — скобка открыта целиком.
 */
@Composable
private fun SolvedFragment(node: RaskobkiNode, state: RaskobkiState, modifier: Modifier) {
    val marks = listOfNotNull("А".takeIf { node.id in state.h }, "★".takeIf { node.id in state.rv }).joinToString(" ")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier) {
        Column(Modifier.weight(1f)) {
            Text("[" + assembledClue(node, state) + "]", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(state.x[node.id] ?: "…", color = raskobkiAnswerColor(), fontWeight = FontWeight.Bold)
        }
        if (marks.isNotEmpty()) Text(marks, color = raskobkiBracketColor(), fontWeight = FontWeight.Bold)
    }
}

private fun assembledClue(node: RaskobkiNode, state: RaskobkiState): String =
    node.parts.joinToString("") { part ->
        when (part) {
            is RaskobkiText -> part.text
            is RaskobkiNode -> state.x[part.id] ?: "…"
        }
    }.replace(Regex("\\s+"), " ").trim()

@Composable
private fun ResultRow(label: String, value: String, hidden: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(
            if (hidden) SPOILER_PLACEHOLDER.take(4) else value,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.spoiler(hidden),
        )
    }
}

internal fun raskobkiTime(seconds: Long): String = "%02d:%02d".format(seconds / 60, seconds % 60)
