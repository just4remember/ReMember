package dev.chaik.remember.feature.games.raskobki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.navigation3.runtime.NavKey
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiAchievement
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import dev.chaik.remember.core.ui.components.ScreenScaffold
import java.time.Instant
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data object RaskobkiAchievementsRoute : NavKey

private enum class AchievementFilter(val label: Int) {
    ALL(R.string.raskobki_achievements_all),
    EARNED(R.string.raskobki_achievements_earned),
    NEW(R.string.raskobki_achievements_new),
}

@Composable
internal fun RaskobkiRecentAchievements(repository: RaskobkiRepository, uid: String, onOpen: () -> Unit) {
    val session = repository.session()
    if (session.uid != uid) return
    val achievements = repository.achievements
    val current by achievements.collection.collectAsState()
    val collection = current.takeIf { it.uid == uid }
    val progress = collection?.progress
    val recent = collection?.catalog.orEmpty()
        .filter { progress?.earned(it.id) == true }
        .sortedByDescending { achievement ->
            val date = progress?.awarded?.get(achievement.id)?.content.orEmpty()
            date.toLongOrNull() ?: runCatching { Instant.parse(date).toEpochMilli() }.getOrDefault(0)
        }.take(8)

    LaunchedEffect(session) { achievements.refresh(session) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProfileHeading(R.string.raskobki_achievements, Modifier.weight(1f))
        ProfileSectionLink(R.string.raskobki_achievements_show_all, onClick = onOpen)
    }
    ProfileCard {
        if (recent.isEmpty()) {
            when {
                collection == null || collection.loading ->
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
                collection.failed -> Text(stringResource(R.string.raskobki_achievements_error))
                else -> Text(stringResource(R.string.raskobki_achievements_empty))
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(recent, key = { it.id }) { achievement ->
                    Column(
                        Modifier.width(72.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            AsyncImage(
                                model = achievement.imageUrl(achievement.thumbnail ?: achievement.image),
                                contentDescription = null,
                                modifier = Modifier.size(56.dp).padding(6.dp),
                            )
                        }
                        Text(
                            achievement.title,
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RaskobkiAchievementsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = context.appContainer.raskobki
    val account by repository.account.collectAsState()
    val session = repository.session()
    val uid = account?.uid?.takeIf { it == session.uid }
    val achievements = repository.achievements
    val current by achievements.collection.collectAsState()
    val collection = current.takeIf { it.uid == uid }
    val progress = collection?.progress
    val entries = collection?.catalog.orEmpty().filter { !it.hidden || progress?.earned(it.id) == true }
    val earned = entries.count { progress?.earned(it.id) == true }
    val unseen = entries.count { progress?.isNew(it.id) == true }
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable(uid) { mutableStateOf(AchievementFilter.ALL) }
    var selected by remember(uid) { mutableStateOf<RaskobkiAchievement?>(null) }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(session, uid) { if (uid != null) achievements.refresh(session) }
    val visible = entries.filter {
        when (filter) {
            AchievementFilter.ALL -> true
            AchievementFilter.EARNED -> progress?.earned(it.id) == true
            AchievementFilter.NEW -> progress?.isNew(it.id) == true
        }
    }
    ScreenScaffold(title = stringResource(R.string.raskobki_achievements), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(colors.surfaceContainerLow).padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (uid == null) {
                item { ProfileCard { Text(stringResource(R.string.raskobki_profile_sign_in_required)) } }
                return@LazyColumn
            }

            item(key = "summary") {
                ProfileCard {
                    if (progress != null) AchievementProgress(earned, entries.size, unseen)
                    if (collection == null || collection.loading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.onSurface)
                    }
                    if (collection?.failed == true) {
                        Text(stringResource(R.string.raskobki_achievements_error), color = colors.error)
                        TextButton(onClick = { scope.launch { achievements.refresh(session, force = true) } }) {
                            Text(stringResource(R.string.game_raskobki_retry))
                        }
                    }
                }
            }
            item(key = "filters") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AchievementFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(stringResource(option.label)) },
                            shape = RoundedCornerShape(13.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerLowest,
                                selectedContainerColor = colors.surfaceContainerHighest,
                                selectedLabelColor = colors.onSurface,
                            ),
                        )
                    }
                }
            }
            if (visible.isEmpty() && progress != null) {
                item(key = "empty") {
                    ProfileCard {
                        Text(
                            stringResource(
                                if (filter == AchievementFilter.NEW) R.string.raskobki_achievements_no_new
                                else R.string.raskobki_achievements_empty,
                            ),
                        )
                    }
                }
            }
            itemsIndexed(visible, key = { _, item -> "achievement:" + item.id }) { index, item ->
                val isNew = progress?.isNew(item.id) == true
                AchievementRow(
                    item = item,
                    earned = progress?.earned(item.id) == true,
                    isNew = isNew,
                    first = index == 0,
                    last = index == visible.lastIndex,
                ) {
                    selected = item
                    if (isNew) scope.launch { achievements.markSeen(session, item.id) }
                }
            }
        }
    }
    selected?.let { item ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(item.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (progress?.earned(item.id) == true) {
                        AsyncImage(model = item.imageUrl(), contentDescription = null, modifier = Modifier.size(112.dp))
                    }
                    Text(item.category, style = MaterialTheme.typography.labelMedium)
                    Text(item.description)
                    Text(
                        stringResource(
                            when {
                                progress?.earned(item.id) == true -> R.string.raskobki_achievement_obtained
                                item.available -> R.string.raskobki_achievement_locked
                                else -> R.string.raskobki_achievement_unavailable
                            },
                        ),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AchievementProgress(earned: Int, total: Int, unseen: Int) {
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(R.string.raskobki_achievements_progress_title),
        style = MaterialTheme.typography.labelLarge,
        color = colors.onSurfaceVariant,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(earned.toString(), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.raskobki_achievements_total, total),
                modifier = Modifier.padding(bottom = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
            )
        }
        if (unseen > 0) {
            Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceContainerHighest) {
                Text(
                    stringResource(R.string.raskobki_achievements_new_count, unseen),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface,
                )
            }
        }
    }
    LinearProgressIndicator(
        progress = { if (total == 0) 0f else earned.toFloat() / total },
        modifier = Modifier.fillMaxWidth().height(7.dp),
        color = colors.onSurface,
        trackColor = colors.surfaceContainerHigh,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
private fun AchievementRow(
    item: RaskobkiAchievement,
    earned: Boolean,
    isNew: Boolean,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
        color = colors.surfaceContainerLowest,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 70.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = if (earned) colors.surfaceContainerHighest else colors.surfaceContainerHigh,
                ) {
                    AsyncImage(
                        model = item.imageUrl(item.thumbnail ?: item.image),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).padding(5.dp),
                        alpha = if (earned) 1f else 0.48f,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(when {
                            isNew -> R.string.raskobki_achievement_new
                            earned -> R.string.raskobki_achievement_obtained
                            else -> R.string.raskobki_achievement_locked
                        }),
                        color = if (isNew) colors.onSurface else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
            }
            if (!last) HorizontalDivider(Modifier.padding(start = 72.dp, end = 12.dp))
        }
    }
}
