package dev.chaik.remember.feature.games.raskobki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import dev.chaik.remember.R
import dev.chaik.remember.core.ui.components.ScreenScaffold
import kotlinx.serialization.Serializable

@Serializable
internal data object RaskobkiExpeditionRoute : NavKey

@Composable
internal fun RaskobkiExpeditionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    ScreenScaffold(title = stringResource(R.string.raskobki_expedition), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize()
                .background(colors.surfaceContainerLow)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProfileCard {
                Text(
                    stringResource(R.string.raskobki_expedition_share_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.raskobki_expedition_copy_profile))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { openRaskobkiSite(context) }) {
                        Text(stringResource(R.string.raskobki_open_site))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp))
                    }
                }
            }
            ProfileHeading(R.string.raskobki_profile_friends)
            ProfileCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Outlined.Group, null, tint = colors.onSurfaceVariant)
                    Text(stringResource(R.string.raskobki_profile_friends_unavailable), color = colors.onSurfaceVariant)
                }
            }
            ProfileHeading(R.string.raskobki_expedition_incoming)
            ProfileCard {
                Text(stringResource(R.string.raskobki_expedition_requests_unavailable), color = colors.onSurfaceVariant)
            }
            ProfileHeading(R.string.raskobki_expedition_outgoing)
            ProfileCard {
                Text(stringResource(R.string.raskobki_expedition_requests_unavailable), color = colors.onSurfaceVariant)
            }
        }
    }
}
