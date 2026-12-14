package dev.chaik.remember.feature.games.raskobki

import androidx.annotation.StringRes
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.settings.RaskobkiTimerMode

/** Что показывать в игре: серию, таймер и цифры результата. Серия и время всё равно считаются на сайте. */
@Composable
internal fun RaskobkiDisplaySection() {
    val store = LocalContext.current.appContainer.settings
    val settings = LocalAppSettings.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DisplaySwitch(R.string.profile_raskobki_streak, R.string.profile_raskobki_streak_hint, settings.raskobkiStreak) { on ->
            store.update { it.copy(raskobkiStreak = on) }
        }
        HorizontalDivider()
        DisplaySwitch(R.string.profile_raskobki_results, R.string.profile_raskobki_results_hint, settings.raskobkiResults) { on ->
            store.update { it.copy(raskobkiResults = on) }
        }
        HorizontalDivider()
        Text(stringResource(R.string.profile_raskobki_timer), fontWeight = FontWeight.SemiBold)
        Column(Modifier.selectableGroup()) {
            RaskobkiTimerMode.entries.forEach { mode ->
                val label = when (mode) {
                    RaskobkiTimerMode.ALWAYS -> R.string.raskobki_profile_timer_full
                    RaskobkiTimerMode.RESULT_ONLY -> R.string.raskobki_profile_timer_result
                    RaskobkiTimerMode.HIDDEN -> R.string.raskobki_profile_timer_hidden
                }
                TimerOption(label, selected = settings.raskobkiTimer == mode) {
                    store.update { it.copy(raskobkiTimer = mode) }
                }
            }
        }
    }
}

@Composable
private fun TimerOption(@StringRes label: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = null,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun DisplaySwitch(@StringRes title: Int, @StringRes hint: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().toggleable(
            value = checked,
            interactionSource = null,
            indication = null,
            role = Role.Switch,
            onValueChange = onChange,
        ),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
    }
}
