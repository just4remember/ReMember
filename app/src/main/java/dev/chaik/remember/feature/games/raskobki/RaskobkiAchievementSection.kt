package dev.chaik.remember.feature.games.raskobki

import android.content.Intent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
        TextButton(onClick = onOpen) {
            Text(stringResource(R.string.raskobki_achievements_show_all))
        }
    }
    ProfileCard {
        if (recent.isEmpty()) {
            when {
                collection == null || collection.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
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
                            color = MaterialTheme.colorScheme.secondaryContainer,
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
    val uid = account?.uid ?: return
    val session = repository.session()
    if (session.uid != uid) return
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
    var inviting by remember(uid) { mutableStateOf(false) }
    var inviteError by remember(uid) { mutableStateOf(false) }
    val count = if (progress != null && entries.isNotEmpty()) {
        stringResource(R.string.raskobki_achievements_count, earned, entries.size)
    } else null

    LaunchedEffect(session) { achievements.refresh(session) }
    val visible = entries.filter {
        when (filter) {
            AchievementFilter.ALL -> true
            AchievementFilter.EARNED -> progress?.earned(it.id) == true
            AchievementFilter.NEW -> progress?.isNew(it.id) == true
        }
    }
    ScreenScaffold(title = stringResource(R.string.raskobki_achievements), onBack = onBack) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            TextButton(enabled = !inviting, onClick = {
                inviting = true
                inviteError = false
                scope.launch {
                    try {
                        val link = repository.referrals.inviteLink(session)
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                        context.appContainer.appLock.allowExternal()
                        context.startActivity(Intent.createChooser(send, null))
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        inviteError = true
                    } finally {
                        inviting = false
                    }
                }
            }) { Text(stringResource(R.string.raskobki_invite)) }
            if (inviteError) Text(stringResource(R.string.raskobki_invite_error), color = MaterialTheme.colorScheme.error)
            if (count != null) {
                Text(
                    if (unseen > 0) "$count · " + stringResource(R.string.raskobki_achievements_new_count, unseen) else count,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (collection == null || collection.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (collection?.failed == true) {
                Text(stringResource(R.string.raskobki_achievements_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { scope.launch { achievements.refresh(session, force = true) } }) {
                    Text(stringResource(R.string.game_raskobki_retry))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AchievementFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter == option,
                        onClick = { filter = option },
                        label = { Text(stringResource(option.label)) },
                    )
                }
            }
            if (visible.isEmpty() && progress != null) {
                Text(
                    stringResource(
                        if (filter == AchievementFilter.NEW) R.string.raskobki_achievements_no_new
                        else R.string.raskobki_achievements_empty,
                    ),
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.id }) { item ->
                    val isEarned = progress?.earned(item.id) == true
                    val isNew = progress?.isNew(item.id) == true
                    Card(
                        onClick = {
                            selected = item
                            if (isNew) scope.launch { achievements.markSeen(session, item.id) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(
                                model = item.imageUrl(item.thumbnail ?: item.image),
                                contentDescription = null,
                                modifier = Modifier.size(44.dp),
                                alpha = if (isEarned) 1f else 0.48f,
                            )
                            Text(item.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(
                                    when {
                                        isNew -> R.string.raskobki_achievement_new
                                        isEarned -> R.string.raskobki_achievement_obtained
                                        else -> R.string.raskobki_achievement_locked
                                    },
                                ),
                                color = if (isNew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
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
