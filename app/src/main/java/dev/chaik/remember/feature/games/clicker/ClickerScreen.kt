package dev.chaik.remember.feature.games.clicker

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import dev.chaik.remember.feature.games.GameBanner
import androidx.compose.material3.FilledTonalIconButton
import kotlinx.coroutines.launch
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.settings.BackSwipe
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.ui.LocalTabVisible
import dev.chaik.remember.core.ui.components.BackGestureLock
import dev.chaik.remember.core.ui.components.ScreenScaffold
import dev.chaik.remember.core.ui.components.SegmentStrip
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlin.math.floor

@Serializable
data object ClickerRoute : NavKey

/** Вкладки игры — полоса над островком. */
private enum class GameTab(val label: Int, val icon: ImageVector) {
    TAP(R.string.clicker_tab_tap, Icons.Outlined.TouchApp),
    UPGRADES(R.string.clicker_tab_upgrades, Icons.Outlined.Style),
    CHAOS(R.string.clicker_tab_chaos, Icons.Outlined.Whatshot),
    DAILY(R.string.clicker_tab_daily, Icons.Outlined.EventAvailable),
}

/** Цвет монеты — тёплое золото, на светлой и тёмной теме. */
val CoinColor = Color(0xFFF2B33D)

@Composable
internal fun CoinIcon(size: Dp, alpha: Float = 1f) {
    val context = LocalContext.current
    val request = remember(context) {
        ImageRequest.Builder(context)
            .data("file:///android_asset/clicker/coin.svg")
            .decoderFactory(SvgDecoder.Factory())
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = Modifier.size(size),
        alpha = alpha,
        colorFilter = ColorFilter.tint(CoinColor),
    )
}

/**
 * Кликер. Вкладки снизу (над островком): «Тап» — плитки (за тап, до уровня, в час),
 * уровень, монеты, планета и энергия; «Улучшения» — карточки по категориям; «Хаос» —
 * временные карточки; «Ежедневные» — задания. Мета-прогрессия (прохождения, звёздная пыль)
 * — кнопкой в шапке.
 */
@Composable
fun ClickerScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val container = LocalContext.current.appContainer
    val viewModel = viewModel { ClickerViewModel(container.clickerStore) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gameVisible = LocalTabVisible.current
    DisposableEffect(lifecycle, viewModel, gameVisible) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onForeground()
                Lifecycle.Event.ON_STOP -> viewModel.onBackground()
                else -> Unit
            }
        }
        if (gameVisible) lifecycle.addObserver(observer)
        onDispose {
            if (gameVisible) {
                lifecycle.removeObserver(observer)
                viewModel.onBackground()
            }
        }
    }
    var metaOpen by remember { mutableStateOf(false) }
    var debugOpen by remember { mutableStateOf(false) }
    var swipeLocked by remember { mutableStateOf(false) }
    val swipeEnabled = LocalAppSettings.current.backSwipe != BackSwipe.OFF
    LaunchedEffect(gameVisible, swipeEnabled) {
        if (!gameVisible || !swipeEnabled) swipeLocked = false
    }

    ScreenScaffold(
        title = stringResource(R.string.game_clicker),
        modifier = modifier,
        onBack = {
            swipeLocked = false
            onBack()
        },
        actions = {
            if (BuildConfig.DEBUG) {
                Box {
                    IconButton(onClick = { debugOpen = true }) { Icon(Icons.Outlined.BugReport, stringResource(R.string.clicker_debug)) }
                    DebugMenu(viewModel, expanded = debugOpen, onDismiss = { debugOpen = false })
                }
            }
            IconButton(onClick = { metaOpen = true }) { Icon(Icons.Outlined.EmojiEvents, stringResource(R.string.clicker_meta)) }
        },
    ) { padding ->
        val engine = viewModel.engine
        if (engine == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@ScreenScaffold
        }
        val categories = remember(engine) { engine.catalog.categories.filterNot { it.temporary || it.hidden } }
        // Главные вкладки переключаются на нижней полосе, карточки листаются в своих разделах.
        val tabs = rememberPagerState { GameTab.entries.size }
        BackGestureLock.Hold(swipeLocked && swipeEnabled && gameVisible && tabs.settledPage == GameTab.TAP.ordinal)
        val upgrades = rememberPagerState { categories.size }
        val chaos = rememberPagerState { ChaosFilter.entries.size }
        LaunchedEffect(tabs.settledPage) {
            // При следующем открытии «Улучшения» начинаются с «Планеты», «Хаос» — с «Моих».
            if (tabs.settledPage != GameTab.UPGRADES.ordinal) upgrades.requestScrollToPage(0)
            if (tabs.settledPage != GameTab.CHAOS.ordinal) chaos.requestScrollToPage(ChaosFilter.MINE.ordinal)
        }
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize()
                    .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            ) {
                HorizontalPager(
                    state = tabs,
                    userScrollEnabled = false,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { page ->
                    when (GameTab.entries[page]) {
                        GameTab.TAP -> TapTab(
                            viewModel = viewModel,
                            swipeLocked = swipeLocked,
                            onToggleSwipe = if (swipeEnabled) ({ swipeLocked = !swipeLocked }) else null,
                        )
                        GameTab.UPGRADES -> UpgradesTab(viewModel, engine, categories, upgrades)
                        GameTab.CHAOS -> ChaosTab(viewModel, engine, chaos)
                        GameTab.DAILY -> DailyTab(viewModel, engine)
                    }
                }
                GameTabs(tabs)
            }
            // Сколько накопилось, пока вас не было, — уведомлением сверху по центру.
            AwayBanner(
                gain = viewModel.awayGain,
                onDone = viewModel::dismissAway,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding() + 8.dp),
            )
        }
    }

    if (viewModel.showGoalReached) GoalReachedDialog(viewModel, viewModel.engine!!)
    if (metaOpen && viewModel.engine != null) MetaProgressDialog(viewModel, viewModel.engine!!, onDismiss = { metaOpen = false })
}

@Composable
private fun GameTabs(pager: PagerState) {
    SegmentStrip(
        items = GameTab.entries,
        pager = pager,
        label = { stringResource(it.label) },
        icon = { it.icon },
        modifier = Modifier.scrollable(
            state = pager,
            orientation = Orientation.Horizontal,
            reverseDirection = ScrollableDefaults.reverseDirection(
                LocalLayoutDirection.current, Orientation.Horizontal, reverseScrolling = false,
            ),
            flingBehavior = PagerDefaults.flingBehavior(pager),
        ),
    )
}

/** Монеты с иконкой — целиком, без сокращений. */
@Composable
fun CoinsLine(coins: Double, large: Boolean, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        CoinIcon(if (large) 32.dp else 26.dp)
        Spacer(Modifier.width(8.dp))
        // Цифры одной ширины (tnum): число растёт справа, а не скачет из стороны в сторону
        Text(
            formatCoinsFull(coins),
            style = (if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall).copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun TapTab(viewModel: ClickerViewModel, swipeLocked: Boolean, onToggleSwipe: (() -> Unit)?) {
    val engine = viewModel.engine ?: return
    val res = LocalContext.current.resources
    val state = viewModel.state
    val stats = engine.stats(state)
    val level = engine.level(state)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val toNext = engine.toNextLevel(state)
        TapStatsRow(stats.tapValue, toNext, engine.toGoal(state), stats.incomePerHour)

        // Уровень — от него зависит вид планеты
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Text(stringResource(R.string.clicker_player_level_short, level), style = MaterialTheme.typography.labelLarge)
            LinearProgressIndicator(
                progress = { engine.levelProgress(state) },
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp)
                    .height(6.dp),
            )
            Text(
                "$level/${engine.catalog.rules.levels.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        CoinsLine(state.coins, large = true, modifier = Modifier.padding(top = 16.dp))
        if (engine.isFrozen(state)) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(R.string.clicker_frozen), modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlanetButton(
                level = level,
                onTap = {
                    val gain = viewModel.tap()
                    if (gain > 0) "+" + formatCoins(gain, res) else null
                },
                modifier = Modifier
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
            if (onToggleSwipe != null) {
                TapControlButton(
                    icon = if (swipeLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                    label = stringResource(if (swipeLocked) R.string.clicker_swipe_unlock else R.string.clicker_swipe_lock),
                    onClick = onToggleSwipe,
                    active = swipeLocked,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp),
                )
            }
        }

        // Внизу: слева — прокачка тапа, справа — энергия
        var tapUpgrades by remember { mutableStateOf(false) }
        val energy = engine.energyOf(state, stats)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            TapControlButton(
                icon = Icons.Outlined.TouchApp,
                label = stringResource(R.string.clicker_tap_upgrades),
                onClick = { tapUpgrades = true },
            )
            Spacer(Modifier.weight(1f))
            Icon(Icons.Outlined.Bolt, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                stringResource(R.string.clicker_energy, floor(energy).toInt(), stats.energyMax.toInt()),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (tapUpgrades) TapUpgradesSheet(viewModel, engine, onDismiss = { tapUpgrades = false })
    }
}

@Composable
private fun TapControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
        shadowElevation = 2.dp,
        modifier = modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label) }
    }
}

@Composable
private fun TapStatsRow(tapValue: Double, toNext: Double?, toGoal: Double, income: Double) {
    val res = LocalContext.current.resources
    val stats = listOf(
        R.string.clicker_stat_tap to tapValue,
        if (toNext != null) R.string.clicker_stat_next to toNext else R.string.clicker_stat_end to toGoal,
        R.string.clicker_stat_hour to income,
    )
    var activeTile by remember { mutableStateOf<Int?>(null) }
    var deadline by remember { mutableLongStateOf(0L) }
    val expiresAt = deadline
    LaunchedEffect(expiresAt) {
        if (expiresAt == 0L) return@LaunchedEffect
        delay((expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        if (deadline == expiresAt) {
            activeTile = null
            deadline = 0L
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        stats.forEachIndexed { index, (label, amount) ->
            Box(Modifier.weight(1f)) {
                StatTile(stringResource(label), formatCoins(amount, res), Modifier.fillMaxWidth()) {
                    val now = SystemClock.elapsedRealtime()
                    val start = if (activeTile == index) maxOf(now, deadline) else now
                    deadline = start + 2_000L
                    activeTile = index
                }
                if (activeTile == index) FullStatPopup(amount)
            }
        }
    }
}

@Composable
private fun FullStatPopup(amount: Double) {
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = anchorBounds.left + Alignment.TopEnd.align(popupContentSize, anchorBounds.size, layoutDirection).x
                val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                val below = anchorBounds.bottom + gap
                val y = if (below <= maxY) below else anchorBounds.top - gap - popupContentSize.height
                return IntOffset(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
            }
        }
    }
    Popup(popupPositionProvider = position, properties = PopupProperties(dismissOnClickOutside = false)) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 6.dp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Text(
                text = formatCoinsFull(amount),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 1.5.dp,
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp, horizontal = 6.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                CoinIcon(14.dp)
                Spacer(Modifier.width(3.dp))
                Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Заглушка «Ежедневных»: шапка с монетами, как у карточек; три задания придумаем позже. */
@Composable
private fun DailyTab(viewModel: ClickerViewModel, engine: dev.chaik.remember.feature.games.clicker.engine.ClickerEngine) {
    Column(Modifier.fillMaxSize()) {
        CoinsHeader(viewModel, engine)
        DailyPlaceholder()
    }
}

@Composable
private fun DailyPlaceholder() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
    ) {
        Icon(Icons.Outlined.EventAvailable, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Text(stringResource(R.string.clicker_daily_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text(
            stringResource(R.string.clicker_daily_soon),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Названия уровней — то, что происходит с планетой. */
private fun levelName(level: Int): Int = when (level) {
    1 -> R.string.clicker_level_lava
    2 -> R.string.clicker_level_rock
    3 -> R.string.clicker_level_oceans
    4 -> R.string.clicker_level_grass
    5 -> R.string.clicker_level_cities
    6 -> R.string.clicker_level_satellite
    7 -> R.string.clicker_level_satellites
    else -> R.string.clicker_level_ring
}

@Composable
private fun DebugMenu(viewModel: ClickerViewModel, expanded: Boolean, onDismiss: () -> Unit) {
    // Необратимое — после подтверждения
    var confirm by remember { mutableStateOf<Int?>(null) }
    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(what)) },
            text = {
                Text(stringResource(if (what == R.string.clicker_debug_restore) R.string.clicker_debug_restore_text else R.string.clicker_debug_reset_meta_text))
            },
            confirmButton = {
                TextButton(onClick = {
                    if (what == R.string.clicker_debug_restore) viewModel.debugRestoreSnapshot() else viewModel.debugResetMeta()
                    confirm = null
                }) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        @Composable
        fun item(label: Int, action: () -> Unit) {
            DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                action()
                onDismiss()
            })
        }
        item(R.string.clicker_debug_hour) { viewModel.debugAway(1.0) }
        item(R.string.clicker_debug_8h) { viewModel.debugAway(8.0) }
        item(if (viewModel.speed == 1) R.string.clicker_debug_speed else R.string.clicker_debug_speed_off, viewModel::debugToggleSpeed)
        item(R.string.clicker_debug_give_coins, viewModel::debugGiveCoins)
        item(R.string.clicker_debug_give_income, viewModel::debugGiveIncome)
        item(R.string.clicker_debug_give_tap, viewModel::debugGiveTap)
        item(R.string.clicker_debug_coins, viewModel::debugCoins)
        item(R.string.clicker_debug_goal, viewModel::debugReachGoal)
        item(R.string.clicker_debug_snapshot, viewModel::debugSnapshot)
        if (viewModel.hasSnapshot) item(R.string.clicker_debug_restore) { confirm = R.string.clicker_debug_restore }
        item(R.string.clicker_debug_reset_meta) { confirm = R.string.clicker_debug_reset_meta }
        item(R.string.clicker_debug_reset, viewModel::debugReset)
    }
}

/**
 * «+ 12 345» с монетой — сколько принёс доход вне игры. Выезжает сверху, само уходит через
 * 3 с; смахнуть можно в любую сторону (уведомление едет за пальцем).
 */
@Composable
private fun AwayBanner(gain: Double?, onDone: () -> Unit, modifier: Modifier = Modifier) {
    // Последняя сумма остаётся на экране, пока уведомление уезжает
    var shown by remember { mutableStateOf(0.0) }
    if (gain != null) shown = gain
    GameBanner(
        event = gain,
        onDismiss = onDone,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("+", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            CoinIcon(20.dp)
            Spacer(Modifier.width(4.dp))
            Text(formatCoinsFull(shown), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
        }
    }
}
