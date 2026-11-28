package dev.chaik.remember.feature.games.fiveletters

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.wordgame.DictionaryRefreshResult
import dev.chaik.remember.core.wordgame.WordGameState
import kotlinx.coroutines.launch

@Composable
internal fun FiveLettersDebugActions(game: WordGameState, onNewRound: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.BugReport, stringResource(R.string.clicker_debug))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.game_dictionary_new_round)) },
                onClick = {
                    expanded = false
                    onNewRound()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.game_dictionary_refresh)) },
                enabled = !refreshing,
                onClick = {
                    expanded = false
                    refreshing = true
                    scope.launch {
                        try {
                            val message = when (container.wordDictionaryUpdater.check(manual = true).await()) {
                                DictionaryRefreshResult.UPDATED -> R.string.game_dictionary_updated
                                DictionaryRefreshResult.CURRENT -> R.string.game_dictionary_current
                                DictionaryRefreshResult.BUSY -> R.string.game_dictionary_busy
                                DictionaryRefreshResult.FAILED -> R.string.game_dictionary_failed
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        } finally {
                            refreshing = false
                        }
                    }
                },
            )

            HorizontalDivider()
            val archive = container.wordDictionary.archiveLabelForRound(game.dictionaryHash)
                ?: stringResource(R.string.game_dictionary_bundled)
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.game_dictionary_answer, game.answer.uppercase()))
                Text(
                    stringResource(R.string.game_dictionary_archive, archive),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
