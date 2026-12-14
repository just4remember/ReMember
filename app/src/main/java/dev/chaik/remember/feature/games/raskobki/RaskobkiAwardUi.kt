package dev.chaik.remember.feature.games.raskobki

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.R
import dev.chaik.remember.core.raskobki.RaskobkiAchievement
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class RaskobkiAwardNotice(val award: RaskobkiAchievement? = null)

@Composable
internal fun RaskobkiAwardDebugButton(onSimulate: () -> Unit, onSimulateNewReleases: () -> Unit) {
    if (!BuildConfig.DEBUG) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.BugReport, stringResource(R.string.raskobki_achievement_debug_menu))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.raskobki_achievement_debug_simulate)) },
                onClick = {
                    expanded = false
                    onSimulate()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.raskobki_debug_simulate_new_releases)) },
                onClick = {
                    expanded = false
                    onSimulateNewReleases()
                },
            )
        }
    }
}

@Composable
internal fun RaskobkiAwardNotifications(
    repository: RaskobkiRepository,
    session: RaskobkiRepository.Session,
    simulated: RaskobkiAwardNotice?,
) {
    val queue = remember(session) { mutableStateListOf<RaskobkiAwardNotice>() }
    LaunchedEffect(repository, session) {
        repository.achievements.awards.collect { (owner, award) ->
            if (owner == session) queue.add(RaskobkiAwardNotice(award))
        }
    }
    LaunchedEffect(simulated) { if (simulated != null) queue.add(simulated) }
    val next = queue.firstOrNull() ?: return
    key(next) {
        val opacity = remember { Animatable(1f) }
        val circleScale = remember { Animatable(0.7f) }
        val expansion = remember { Animatable(0f) }
        val details = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            circleScale.animateTo(1f, tween(190, easing = FastOutSlowInEasing))
            expansion.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
            details.animateTo(1f, tween(180))
            delay(3_000)
            opacity.animateTo(0f, tween(180))
            queue.removeAt(0)
        }
        Box(Modifier.fillMaxWidth()) {
            Popup(alignment = Alignment.TopCenter, properties = PopupProperties(focusable = false)) {
                Layout(
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp).alpha(opacity.value),
                    content = {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shadowElevation = 6.dp,
                        ) {}
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                            AwardRow(next.award, stringResource(R.string.raskobki_achievement_popup))
                        }
                    },
                ) { (shell, row), constraints ->
                    val content = row.measure(constraints.copy(minHeight = 0))
                    val circle = content.height.coerceAtMost(content.width)
                    val width = lerp(circle, content.width, expansion.value)
                    val background = shell.measure(Constraints.fixed(width, content.height))
                    layout(content.width, content.height) {
                        background.placeRelativeWithLayer((content.width - width) / 2, 0) {
                            scaleX = circleScale.value
                            scaleY = circleScale.value
                        }
                        if (details.value > 0f) {
                            content.placeRelativeWithLayer(0, 0) { alpha = details.value }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AwardRow(
    award: RaskobkiAchievement?,
    subtitle: String,
    modifier: Modifier = Modifier.fillMaxWidth().padding(12.dp),
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = award?.imageUrl(award.thumbnail ?: award.image)
        if (icon == null) Icon(Icons.Outlined.Star, null, Modifier.size(44.dp))
        else AsyncImage(model = icon, contentDescription = null, modifier = Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Text(award?.title ?: stringResource(R.string.raskobki_achievement_debug_sample), style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun RaskobkiResultAwards(repository: RaskobkiRepository, session: RaskobkiRepository.Session, releaseId: String) {
    val collection by repository.achievements.collection.collectAsState()
    val progress = collection.takeIf { it.uid == session.uid }?.progress ?: return
    val awards = collection.catalog.filter { progress.earned(it.id) && progress.earnedIn[it.id] == releaseId }
    if (awards.isEmpty()) return
    val scope = rememberCoroutineScope()
    var selected by remember(session, releaseId) { mutableStateOf<RaskobkiAchievement?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.raskobki_achievements_for_release), style = MaterialTheme.typography.titleMedium)
        awards.forEach { award ->
            Surface(
                onClick = {
                    selected = award
                    scope.launch { repository.achievements.markSeen(session, award.id) }
                },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                AwardRow(
                    award,
                    stringResource(if (progress.isNew(award.id)) R.string.raskobki_achievement_new else R.string.raskobki_achievement_obtained),
                )
            }
        }
    }
    selected?.let { award ->
        AlertDialog(
            onDismissRequest = { selected = null },
            text = { AwardRow(award, award.description, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}
