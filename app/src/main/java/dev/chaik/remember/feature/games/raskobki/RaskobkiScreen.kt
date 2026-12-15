package dev.chaik.remember.feature.games.raskobki

import dev.chaik.remember.BuildConfig

import dev.chaik.remember.core.feedback.openExternalLink
import dev.chaik.remember.core.ui.components.SkeletonBox
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.layout.ContentScale
import coil3.svg.SvgDecoder
import coil3.request.ImageRequest
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.request.SuccessResult
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavKey
import dev.chaik.remember.R
import dev.chaik.remember.core.reminders.NotificationIds
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.ui.LocalTabVisible
import dev.chaik.remember.core.raskobki.RaskobkiCatalog
import dev.chaik.remember.core.raskobki.RaskobkiCatalogSyncResult
import dev.chaik.remember.core.raskobki.RaskobkiManualSyncIntervalMillis
import dev.chaik.remember.core.raskobki.RaskobkiAccount
import dev.chaik.remember.core.raskobki.RaskobkiGrade
import dev.chaik.remember.core.raskobki.RaskobkiLoad
import dev.chaik.remember.core.raskobki.RaskobkiMode
import dev.chaik.remember.core.raskobki.RaskobkiStart
import dev.chaik.remember.core.raskobki.RaskobkiState
import dev.chaik.remember.core.raskobki.RaskobkiZone
import dev.chaik.remember.core.raskobki.raskobkiStreak
import dev.chaik.remember.core.raskobki.raskobkiToday
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.ui.components.ScreenScaffold
import dev.chaik.remember.core.ui.components.StreakFlame
import dev.chaik.remember.core.ui.components.rememberSwipeBackModifier
import dev.chaik.remember.core.ui.components.streakColor
import dev.chaik.remember.feature.games.GameBanner
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object RaskobkiRoute : NavKey

private val CellShape = RoundedCornerShape(10.dp)
private val CellSpacing = 4.dp
private val CalendarGridInset = 3.dp
private const val WEEKS_IN_GRID = 6

/** Сайт игры: выпуски, которых нет в приложении, имя и аватар. */
internal fun openRaskobkiSite(context: Context, path: String = "") =
    openRaskobkiLink(context, "${BuildConfig.RASKOBKI_SITE_URL}/$path")

internal fun openRaskobkiDay(context: Context, day: LocalDate) =
    openRaskobkiSite(context, "${BuildConfig.RASKOBKI_PLAY_PATH}/$day")

/** Поддержать автора игры. */
internal const val RASKOBKI_PATREON = BuildConfig.RASKOBKI_PATREON_URL
internal const val RASKOBKI_BOOSTY = BuildConfig.RASKOBKI_BOOSTY_URL

/** Открыть ссылку в браузере (блокировка приложения при этом не срабатывает). */
internal fun openRaskobkiLink(context: Context, url: String) = openExternalLink(context, url)

/** Цвет скобок: свой из профиля или акцент темы. */
@Composable
internal fun raskobkiBracketColor(): Color {
    val custom by LocalContext.current.appContainer.raskobki.bracketColor.collectAsState()
    return custom?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurface
}

/** Цвет верных ответов: свой из профиля или цвет темы. */
@Composable
internal fun raskobkiAnswerColor(): Color {
    val custom by LocalContext.current.appContainer.raskobki.answerColor.collectAsState()
    return custom?.let { Color(it) } ?: MaterialTheme.colorScheme.onSurface
}

/** Название игры с толстыми скобками, как в тексте загадки. */
internal fun raskobkiTitle(title: String, accent: Color): AnnotatedString = buildAnnotatedString {
    title.forEach { char ->
        if (char == '[' || char == ']') withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Black)) { append(char) }
        else append(char)
    }
}

/** Ра[скобки]: находка дня, серия, календарь выпусков. */
@Composable
fun RaskobkiScreen(
    onBack: () -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenRelease: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = context.appContainer.raskobki
    // Напоминание могло прийти, пока приложение уже было открыто: зашли в игру — оно не нужно
    LaunchedEffect(Unit) { NotificationManagerCompat.from(context).cancel(NotificationIds.RASKOBKI) }
    val progress by repository.progress.collectAsState()
    val account by repository.account.collectAsState()
    val ready by repository.ready.collectAsState()
    val config by repository.config.collectAsState()
    val pendingReleases by repository.pendingReleases.collectAsState()
    val catalog by repository.catalog.collectAsState()
    val catalogFailed by repository.catalogFailed.collectAsState()
    val sectionPager = rememberPagerState { RaskobkiSection.entries.size }
    val section = RaskobkiSection.entries[sectionPager.settledPage]
    var screenCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var dateCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val swipeBack = rememberSwipeBackModifier(
        enabled = LocalTabVisible.current,
        canStart = { position ->
            val screen = screenCoordinates
            val date = dateCoordinates
            section != RaskobkiSection.Daily || screen?.isAttached != true || date?.isAttached != true ||
                !date.boundsInRoot().contains(screen.localToRoot(position))
        },
        minimumFlingProgress = 0.1f,
    ) { movingRight ->
        !sectionPager.isScrollInProgress &&
            (section == RaskobkiSection.Daily || section == RaskobkiSection.Secrets && !movingRight)
    }
    val debugNew by repository.debugNewReleases.collectAsState()
    var help by rememberSaveable { mutableStateOf(false) }
    var calendar by remember { mutableStateOf(false) }
    var simulated by remember { mutableStateOf<RaskobkiAwardNotice?>(null) }
    val session = remember(account) { repository.session() }
    val scope = rememberCoroutineScope()
    var canRefreshCatalog by remember { mutableStateOf(true) }
    var catalogRefreshing by remember { mutableStateOf(false) }
    var refreshNotice by remember { mutableStateOf<RaskobkiCatalogSyncResult?>(null) }
    fun refreshCatalog() {
        if (!canRefreshCatalog) return
        canRefreshCatalog = false
        refreshNotice = null
        catalogRefreshing = true
        scope.launch {
            try {
                coroutineScope {
                    // При быстром ответе удерживаем блокировку жеста до конца интервала.
                    launch {
                        delay(RaskobkiManualSyncIntervalMillis)
                        catalogRefreshing = false
                    }
                    refreshNotice = try {
                        repository.syncCatalog(manual = true)
                    } finally {
                        catalogRefreshing = false
                    }
                }
            } finally {
                canRefreshCatalog = true
            }
        }
    }
    val today by produceState(raskobkiToday()) {
        while (true) {
            value = raskobkiToday()
            delay(1_000)
        }
    }
    val dates = remember(catalog, progress.keys, today) {
        val known = if (catalog.snapshot == null) progress.keys else catalog.days.keys.map(LocalDate::parse)
        (known + today).filter { it in RaskobkiStart..today }.distinct().sorted()
    }
    val pager = rememberPagerState(initialPage = dates.lastIndex) { dates.size }
    var previousDates by remember { mutableStateOf(dates) }
    LaunchedEffect(dates) {
        if (previousDates != dates) {
            val prior = previousDates.getOrNull(pager.settledPage)
            val target = if (prior == previousDates.lastOrNull()) dates.lastIndex else dates.indexOf(prior).coerceAtLeast(0)
            pager.scrollToPage(target)
            previousDates = dates
        }
    }
    val haptics = LocalHapticFeedback.current
    val gameHaptics = LocalAppSettings.current.gameHaptics
    LaunchedEffect(pager, gameHaptics) {
        snapshotFlow { pager.currentPage }.drop(1).collect {
            if (gameHaptics) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }
    // Серию можно скрыть в «Настройки → Профиль»: тогда нет ни карточки, ни отметок в календаре
    val showStreak = LocalAppSettings.current.raskobkiStreak
    val streak = remember(progress, today, showStreak, catalog) {
        if (showStreak) raskobkiStreak(progress, today, catalog.skippedDays) else emptyList()
    }
    // Обновляемся и при открытии экрана, и при возврате в приложение, например с сайта
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && LocalTabVisible.current
    val metrics = LocalContext.current.appContainer.raskobkiMetrics
    LaunchedEffect(account?.uid, resumed, config.mode, config.progressPathTemplate) {
        if (resumed) {
            runCatching { repository.sync() }
            metrics.flush()
        }
    }
    LaunchedEffect(section) {
        when (section) {
            RaskobkiSection.Daily -> repository.markCatalogSectionSeen(partners = false)
            RaskobkiSection.Partners -> repository.markCatalogSectionSeen(partners = true)
            RaskobkiSection.Secrets -> Unit
        }
    }
    LaunchedEffect(resumed) {
        if (resumed) repository.syncCatalog()
    }
    LaunchedEffect(resumed, today) {
        if (resumed && ZonedDateTime.now(RaskobkiZone).hour == 0) {
            val now = ZonedDateTime.now(RaskobkiZone)
            val check = today.atStartOfDay(RaskobkiZone).plusSeconds(20)
            if (now < check) {
                delay(Duration.between(now, check).toMillis())
                repository.syncCatalog(afterMidnight = true)
            }
        }
    }

    ScreenScaffold(
        title = stringResource(R.string.game_raskobki),
        styledTitle = raskobkiTitle(stringResource(R.string.game_raskobki), raskobkiBracketColor()),
        modifier = modifier.onGloballyPositioned { screenCoordinates = it }.then(swipeBack),
        onBack = onBack,
        actions = {
            RaskobkiAwardDebugButton(
                onSimulate = { simulated = RaskobkiAwardNotice() },
                onSimulateNewReleases = repository::simulateNewReleases,
            )
            RaskobkiHelpAndProfile(account, onHelp = { help = true }, onProfile = onOpenProfile)
        },
    ) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(vertical = 4.dp),
        ) {
            RaskobkiSections(
                section = section,
                pagePosition = { sectionPager.currentPage + sectionPager.currentPageOffsetFraction },
                isPaging = sectionPager.isScrollInProgress,
                newDaily = catalog.newDaily || debugNew.newDaily,
                newPartners = catalog.newPartners || debugNew.newPartners,
                modifier = Modifier.padding(horizontal = 16.dp),
            ) { target ->
                if (target == section && target != RaskobkiSection.Secrets) {
                    repository.markCatalogSectionSeen(target == RaskobkiSection.Partners)
                }
                scope.launch { sectionPager.scrollToPage(target.ordinal) }
            }
            HorizontalPager(
                state = sectionPager,
                pageSpacing = 20.dp,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { page ->
                when (val visible = RaskobkiSection.entries[page]) {
                    RaskobkiSection.Daily -> DailyCatalogRefresh(
                        enabled = canRefreshCatalog,
                        refreshing = catalogRefreshing,
                        result = refreshNotice,
                        onRefresh = ::refreshCatalog,
                        onDismiss = { refreshNotice = null },
                    ) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                if (showStreak) StreakCard(streak.size, ready, Modifier.weight(1f).fillMaxHeight())
                                CountdownCard(Modifier.weight(1f).fillMaxHeight())
                            }
                            Text(stringResource(R.string.raskobki_home_title), fontWeight = FontWeight.Bold, fontSize = 24.sp)
                            DaySwitcher(
                                pager = pager,
                                dates = dates,
                                onMove = { offset ->
                                    val target = pager.currentPage + offset
                                    if (target in dates.indices) scope.launch { pager.animateScrollToPage(target) }
                                },
                                onCalendar = { calendar = true },
                                modifier = Modifier.onGloballyPositioned { dateCoordinates = it },
                            )
                            val day = dates.getOrElse(pager.settledPage) { today }
                            val entry = catalog.days[day.toString()]
                            RaskobkiCard(Modifier.fillMaxWidth()) {
                                if (entry?.publicationStatus == "available" || entry == null && catalog.snapshot == null) {
                                    DayCard(
                                        day = day,
                                        progress = progress,
                                        ready = ready,
                                        websiteOnly = config.mode == RaskobkiMode.WEBSITE,
                                        pendingReleases = pendingReleases,
                                        modifier = Modifier.fillMaxWidth(),
                                        onOpen = onOpenDay,
                                    )
                                } else {
                                    Text(stringResource(raskobkiDayStatus(entry?.publicationStatus.orEmpty())), Modifier.padding(16.dp))
                                }
                            }
                        }
                    }
                    RaskobkiSection.Partners, RaskobkiSection.Secrets -> RaskobkiCollection(
                        section = visible,
                        catalog = catalog,
                        catalogFailed = catalogFailed,
                        websiteOnly = config.mode == RaskobkiMode.WEBSITE,
                        onOpen = onOpenRelease,
                        onSignIn = onOpenProfile,
                        modifier = Modifier.fillMaxSize(),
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
    if (calendar) {
        CalendarDialog(
            today = today,
            selectedDay = dates.getOrElse(pager.settledPage) { today },
            progress = progress,
            streak = streak,
            dates = dates,
            catalog = catalog,
            onPick = {
                calendar = false
                // Только выбрать день: карточка загрузится, а игру откроет кнопка «Играть»
                scope.launch { dates.indexOf(it).takeIf { index -> index >= 0 }?.let { index -> pager.scrollToPage(index) } }
            },
            onDismiss = { calendar = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DailyCatalogRefresh(
    enabled: Boolean,
    refreshing: Boolean,
    result: RaskobkiCatalogSyncResult?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()
    val colors = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(RaskobkiCatalogSyncResult.Unchanged) }
    if (result != null) shown = result
    val failed = shown == RaskobkiCatalogSyncResult.Failed
    Box(Modifier.fillMaxSize().pullToRefresh(refreshing, state, enabled = enabled, onRefresh = onRefresh)) {
        content()
        PullToRefreshDefaults.Indicator(
            state = state,
            isRefreshing = refreshing,
            modifier = Modifier.align(Alignment.TopCenter),
            color = colors.onSurface,
            containerColor = colors.surfaceContainerHighest,
        )
        GameBanner(
            event = result,
            onDismiss = onDismiss,
            shape = RoundedCornerShape(20.dp),
            color = if (failed) colors.errorContainer else colors.surfaceContainerHighest,
            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            val label = when (shown) {
                RaskobkiCatalogSyncResult.Updated -> R.string.raskobki_catalog_refresh_updated
                RaskobkiCatalogSyncResult.Unchanged -> R.string.raskobki_catalog_refresh_unchanged
                RaskobkiCatalogSyncResult.Failed -> R.string.raskobki_catalog_refresh_failed
            }
            Text(
                stringResource(label),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (failed) colors.onErrorContainer else colors.onSurface,
            )
        }
    }
}

@Composable
internal fun RaskobkiHelpAndProfile(account: RaskobkiAccount?, onHelp: () -> Unit, onProfile: () -> Unit) {
    IconButton(onClick = onHelp) {
        Icon(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(R.string.raskobki_help))
    }
    IconButton(onClick = onProfile) {
        if (account == null) Icon(Icons.Outlined.PersonOutline, stringResource(R.string.raskobki_sign_in))
        else RaskobkiAvatar(account, 32)
    }
}

@Composable
private fun RaskobkiCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 4.dp,
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun RaskobkiKicker(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        letterSpacing = 1.sp,
        modifier = modifier,
    )
}

@Composable
private fun StreakCard(days: Int, ready: Boolean, modifier: Modifier = Modifier) {
    RaskobkiCard(modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            RaskobkiKicker(stringResource(R.string.raskobki_streak))
            if (ready) {
                StreakFlame(days, suffix = pluralStringResource(R.plurals.raskobki_days_word, days))
            } else {
                Text("—", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun CountdownCard(modifier: Modifier = Modifier) {
    var left by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now(RaskobkiZone)
            left = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(RaskobkiZone)).seconds
            delay(1_000)
        }
    }
    RaskobkiCard(modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            RaskobkiKicker(stringResource(R.string.raskobki_next_layer))
            Text(
                "%02d:%02d:%02d".format(left / 3600, left % 3600 / 60, left % 60),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

/** Стрелки стоят на месте, свайпом листается сама дата; нажатие на дату открывает календарь. */
@Composable
private fun DaySwitcher(
    pager: PagerState,
    dates: List<LocalDate>,
    onMove: (Int) -> Unit,
    onCalendar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val move by rememberUpdatedState(onMove)
    RaskobkiCard(modifier.fillMaxWidth().pointerInput(Unit) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onHorizontalDrag = { _, amount -> distance += amount },
            onDragEnd = {
                if (distance != 0f) move(if (distance < 0f) 1 else -1)
            },
        )
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMove(-1) }, enabled = pager.currentPage > 0) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.raskobki_previous_day))
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f), userScrollEnabled = false) { page ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = stringResource(R.string.raskobki_calendar), onClick = onCalendar)
                        .padding(vertical = 10.dp),
                ) {
                    Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        dates.getOrElse(page) { dates.last() }.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault())),
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            IconButton(onClick = { onMove(1) }, enabled = pager.currentPage < pager.pageCount - 1) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.raskobki_next_day))
            }
        }
    }
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun DayCard(
    day: LocalDate,
    progress: Map<LocalDate, RaskobkiState>,
    ready: Boolean,
    websiteOnly: Boolean,
    pendingReleases: Set<String>,
    modifier: Modifier,
    onOpen: (LocalDate) -> Unit,
) {
    val context = LocalContext.current
    val repository = context.appContainer.raskobki
    val width = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
    val height = with(LocalDensity.current) { ART_HEIGHT.roundToPx() }
    var attempt by remember(day) { mutableIntStateOf(0) }
    var displayed by remember(repository) { mutableStateOf(DayCardFrame(day)) }
    LaunchedEffect(repository, day, attempt, websiteOnly, width, height) {
        if (websiteOnly) {
            displayed = DayCardFrame(day, RaskobkiLoad.WebsiteMode)
            return@LaunchedEffect
        }
        coroutineScope {
            val placeholder = launch {
                delay(180)
                displayed = DayCardFrame(day)
            }
            suspend fun decodeArt(file: java.io.File): coil3.Image? {
                val request = ImageRequest.Builder(context)
                    .data(file)
                    .size(width, height)
                    .decoderFactory(SvgDecoder.Factory())
                    .build()
                return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image
            }
            repository.observePuzzle(day).collectLatest { load ->
                val puzzle = (load as? RaskobkiLoad.Ready)?.puzzle
                val artPuzzle = puzzle
                val cachedArt = artPuzzle?.let { repository.cardArt(it, downloadMissing = false) }
                placeholder.cancel()
                val art = cachedArt?.let { decodeArt(it) }
                val needsArt = artPuzzle?.cardImage != null && cachedArt == null
                displayed = DayCardFrame(day, load, art, artLoading = needsArt)
                if (needsArt) {
                    val downloaded = repository.cardArt(artPuzzle)?.let { decodeArt(it) }
                    displayed = DayCardFrame(day, load, downloaded)
                }
            }
        }
    }
    val target = if (websiteOnly) DayCardFrame(day, RaskobkiLoad.WebsiteMode) else displayed
    updateTransition(target, label = "raskobkiDayCard").Crossfade(
        modifier = modifier,
        animationSpec = tween(180),
        contentKey = { it.day to it.load },
    ) { frame ->
        DayCardContent(
            frame = frame,
            state = progress[frame.day],
            ready = ready,
            active = frame == target && frame.day == day,
            pending = "${frame.day}-q1" in pendingReleases,
            onOpen = { onOpen(frame.day) },
            onRetry = { attempt++ },
        )
    }
}

private data class DayCardFrame(
    val day: LocalDate,
    val load: RaskobkiLoad? = null,
    val art: coil3.Image? = null,
    val artLoading: Boolean = false,
)

@Composable
private fun DayCardContent(
    frame: DayCardFrame,
    state: RaskobkiState?,
    ready: Boolean,
    active: Boolean,
    pending: Boolean,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    val (day, load, art, artLoading) = frame
    val puzzle = (load as? RaskobkiLoad.Ready)?.puzzle
    val cardPartner = puzzle?.partnership?.takeUnless { it.inGameOnly }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .then(if (ready && active && puzzle != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Выпуск ещё грузится — заготовка карточки с бегущим бликом: видно, что не зависло
        when {
            ready && load == null -> {
                SkeletonBox(Modifier.fillMaxWidth(0.55f).height(22.dp))
                SkeletonBox(Modifier.fillMaxWidth().height(14.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.8f).height(14.dp))
            }
            puzzle != null && cardPartner != null -> {
                RaskobkiPartnerDetails(cardPartner, puzzle.cardText, compact = true)
            }
            else -> {
                Text(
                    when {
                        !ready -> "—"
                        state?.c == true -> stringResource(R.string.raskobki_found)
                        else -> stringResource(R.string.raskobki_waiting)
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
                puzzle?.cardText?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (art != null) {
            Image(
                painter = remember(art, context) { art.asPainter(context) },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(ART_HEIGHT),
            )
        } else if (artLoading || ready && load == null) {
            SkeletonBox(Modifier.fillMaxWidth().height(ART_HEIGHT), corner = 12.dp)
        }
        when (load) {
            null -> Unit
            is RaskobkiLoad.Ready -> Button(
                onClick = onOpen,
                enabled = ready && active,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val label = when {
                    state?.c == true -> R.string.raskobki_show_result
                    state?.s.isNullOrEmpty() -> R.string.raskobki_start
                    else -> R.string.raskobki_continue
                }
                Text(stringResource(label))
                Spacer(Modifier.size(8.dp))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp))
            }
            RaskobkiLoad.WebsiteMode -> Button(
                onClick = { openRaskobkiDay(context, day) },
                enabled = active,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.raskobki_open_website))
                Spacer(Modifier.size(6.dp))
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
            }
            RaskobkiLoad.Failed, RaskobkiLoad.OnlyOnSite -> Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = onRetry,
                    enabled = active,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.game_raskobki_retry), textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { openRaskobkiDay(context, day) },
                    enabled = active,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.raskobki_open_website), textAlign = TextAlign.Center)
                    Spacer(Modifier.size(6.dp))
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                }
            }
        }
        if (pending) RaskobkiPendingSync()
        if (puzzle != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PuzzleLabel(stringResource(R.string.raskobki_era), puzzle.era, Modifier.weight(1f))
                PuzzleLabel(stringResource(R.string.raskobki_region), puzzle.region, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun RaskobkiPendingSync(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.raskobki_pending_sync),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun PuzzleLabel(label: String, value: String, modifier: Modifier = Modifier) {
    // Подпись и значение одной строкой: «ЭПОХА: Девяностые»; не влезает — шрифт сам меньше
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)) {
                append(label.uppercase())
                append(":")
            }
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(value) }
        },
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarDialog(
    today: LocalDate,
    selectedDay: LocalDate,
    progress: Map<LocalDate, RaskobkiState>,
    streak: List<LocalDate>,
    dates: List<LocalDate>,
    catalog: RaskobkiCatalog,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val first = YearMonth.from(dates.first())
    val months = ChronoUnit.MONTHS.between(first, YearMonth.from(today)).toInt() + 1
    val selectedMonth = ChronoUnit.MONTHS.between(first, YearMonth.from(selectedDay)).toInt()
    val pager = rememberPagerState(initialPage = selectedMonth.coerceIn(0, months - 1)) { months }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val selectable = remember(dates) { dates.toSet() }
    // Сколько всего скобок, узнаём из выпуска; незаконченные дни редки, а выпуски лежат в кеше
    val repository = LocalContext.current.appContainer.raskobki
    val unfinished = remember(progress) { progress.filterValues { !it.c && it.s.isNotEmpty() }.keys }
    val totals = remember(unfinished, catalog) { unfinished.mapNotNull { day -> repository.cachedTotal(day)?.let { day to it } }.toMap() }

    BasicAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.padding(12.dp)) {
                val month = first.plusMonths(pager.currentPage.toLong())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                        enabled = pager.currentPage > 0,
                    ) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.raskobki_previous_month)) }
                    Text(
                        month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.getDefault())).replaceFirstChar { it.titlecase() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                        enabled = pager.currentPage < months - 1,
                    ) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.raskobki_next_month)) }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.editor_close))
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(CellSpacing),
                    modifier = Modifier.padding(horizontal = CalendarGridInset, vertical = 6.dp),
                ) {
                    DayOfWeek.entries.forEach { day ->
                        Text(
                            day.getDisplayName(TextStyle.SHORT, Locale.getDefault()).replaceFirstChar { it.titlecase() },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cell = (maxWidth - CalendarGridInset * 2 - CellSpacing * 6) / 7
                    // Высота постоянная — 6 недель, окно не прыгает при смене месяца
                    HorizontalPager(
                        state = pager,
                        pageSpacing = 16.dp,
                        modifier = Modifier.height(cell * WEEKS_IN_GRID + CellSpacing * (WEEKS_IN_GRID - 1)),
                        key = { it },
                    ) { page ->
                        MonthCells(first.plusMonths(page.toLong()), cell, today, progress, totals, streak, selectable, catalog, onPick)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthCells(
    month: YearMonth,
    cell: Dp,
    today: LocalDate,
    progress: Map<LocalDate, RaskobkiState>,
    totals: Map<LocalDate, Int>,
    streak: List<LocalDate>,
    selectable: Set<LocalDate>,
    catalog: RaskobkiCatalog,
    onPick: (LocalDate) -> Unit,
) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val days = List(offset) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    Column(
        Modifier.padding(horizontal = CalendarGridInset),
        verticalArrangement = Arrangement.spacedBy(CellSpacing),
    ) {
        days.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(CellSpacing)) {
                week.forEach { day ->
                    if (day == null) Spacer(Modifier.size(cell))
                    else CalendarCell(day, today, progress[day], totals[day], day in streak, streak.size, day in selectable,
                        catalog.days[day.toString()]?.publicationStatus, onPick, Modifier.size(cell))
                }
            }
        }
    }
}

/** Квадратная ячейка дня, как в большом календаре приложения. */
@Composable
private fun CalendarCell(
    day: LocalDate,
    today: LocalDate,
    state: RaskobkiState?,
    total: Int?,
    inStreak: Boolean,
    streakDays: Int,
    open: Boolean,
    publication: String?,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val done = state?.c == true
    val marker = when {
        done -> RaskobkiGrade.of(state.score).roman
        !state?.s.isNullOrEmpty() && total != null -> "${state.s.size}/$total"
        else -> null
    }
    Box(modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.matchParentSize()
                .clip(CellShape)
                .background(
                    when {
                        done -> colors.surfaceContainerHigh
                        open && (publication == null || publication == "available") -> colors.surfaceContainerHighest
                        else -> Color.Transparent
                    },
                )
                .then(if (day == today) Modifier.border(1.5.dp, colors.onSurface, CellShape) else Modifier)
                .then(if (open) Modifier.clickable { onPick(day) } else Modifier),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    day.dayOfMonth.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (day == today) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        !open || publication != null && publication != "available" -> colors.outline
                        else -> colors.onSurface
                    },
                )
                if (marker != null) {
                    Text(marker, fontSize = 9.sp, lineHeight = 10.sp, color = colors.onSurface)
                }
            }
        }
        if (inStreak) {
            Icon(
                Icons.Filled.LocalFireDepartment,
                contentDescription = null,
                tint = streakColor(streakDays) ?: colors.onSurface,
                modifier = Modifier.align(AbsoluteAlignment.TopRight)
                    .absoluteOffset(x = CalendarGridInset, y = -CalendarGridInset)
                    .size(14.dp),
            )
        }
    }
}

/** Высота картинки выпуска на карточке дня. */
private val ART_HEIGHT = 100.dp
