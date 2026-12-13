package dev.chaik.remember.feature.games.raskobki

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiCatalog
import dev.chaik.remember.core.raskobki.RaskobkiCatalogCard
import dev.chaik.remember.core.raskobki.RaskobkiLoad
import dev.chaik.remember.core.raskobki.RaskobkiSecretImport
import dev.chaik.remember.core.raskobki.RaskobkiState
import dev.chaik.remember.core.raskobki.RaskobkiZone
import dev.chaik.remember.core.raskobki.raskobkiToday
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

internal enum class RaskobkiSection(val label: Int) {
    Daily(R.string.raskobki_tab_daily), Partners(R.string.raskobki_tab_partners), Secrets(R.string.raskobki_tab_secrets)
}

internal fun raskobkiDayStatus(status: String) = when (status) {
    "missing", "skipped" -> R.string.raskobki_day_missing
    "upstream_unavailable" -> R.string.raskobki_source_unavailable
    else -> R.string.raskobki_day_pending
}

@Composable
internal fun RaskobkiSections(
    section: RaskobkiSection,
    newDaily: Boolean,
    newPartners: Boolean,
    onSelect: (RaskobkiSection) -> Unit,
) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth()) {
            RaskobkiSection.entries.forEach { item ->
                val active = item == section
                val accent = MaterialTheme.colorScheme.primary
                Box(
                    Modifier.weight(1f).heightIn(min = 46.dp)
                        .semantics { selected = active }
                        .clickable(role = Role.Tab) { onSelect(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.padding(horizontal = 3.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (item == RaskobkiSection.Daily && newDaily || item == RaskobkiSection.Partners && newPartners) {
                            Text(stringResource(R.string.raskobki_new_release), color = accent,
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Text(stringResource(item.label), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold)
                    }
                    if (active) Box(Modifier.align(Alignment.BottomCenter).size(width = 32.dp, height = 3.dp)
                        .clip(RoundedCornerShape(2.dp)).background(accent))
                }
            }
        }
    }
}

@Composable
internal fun RaskobkiCollection(
    section: RaskobkiSection,
    catalog: RaskobkiCatalog,
    catalogFailed: Boolean,
    websiteOnly: Boolean,
    onOpen: (String, Boolean) -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val repository = LocalContext.current.appContainer.raskobki
    val secret = section == RaskobkiSection.Secrets
    val secrets by repository.secrets.collectAsState()
    val account by repository.account.collectAsState()
    val progress by repository.releaseProgress.collectAsState()
    val scope = rememberCoroutineScope()
    // Keep an unsubmitted link in memory only, even when Android saves navigation state.
    var url by remember(account?.uid) { mutableStateOf("") }
    var opened by rememberSaveable(section, account?.uid) { mutableStateOf<String?>(null) }
    var importStatus by remember(account?.uid) { mutableStateOf<RaskobkiSecretImport?>(null) }
    var importing by remember(account?.uid) { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    val cards = remember(catalog, secret, secrets) {
        if (secret) secrets.map { it.card }
        else catalog.partners.values.sortedWith(compareByDescending<RaskobkiCatalogCard> { it.startDay }.thenBy { it.releaseId })
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = if (secret) 72.dp else 0.dp)) {
            item {
                Text(stringResource(if (secret) R.string.raskobki_secret_title else R.string.raskobki_partners_title),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            if (secret) {
                item { Text(stringResource(R.string.raskobki_my_collection), fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge) }
            }
            if (cards.isEmpty()) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (secret) Icon(Icons.Outlined.Lock, null, Modifier.padding(bottom = 8.dp))
                            Text(stringResource(when {
                                secret -> R.string.raskobki_no_secrets
                                catalogFailed -> R.string.raskobki_source_unavailable
                                catalog.snapshot == null -> R.string.raskobki_loading_release
                                else -> R.string.raskobki_no_partners
                            }), textAlign = TextAlign.Center)
                            if (!secret && catalogFailed) TextButton(onClick = { scope.launch { repository.syncCatalog() } }) {
                                Text(stringResource(R.string.game_raskobki_retry))
                            }
                        }
                    }
                }
            }
            items(cards, key = { it.releaseId }) { card ->
                val start = if (secret) secrets.firstOrNull { it.card.releaseId == card.releaseId }?.addedAt?.let {
                    Instant.ofEpochMilli(it).atZone(RaskobkiZone).toLocalDate()
                } else card.startDay
                val state = progress[card.releaseId]
                val today = raskobkiToday()
                val isNew = state == null && start != null && start in today.minusDays(6)..today
                val expanded = opened == card.releaseId
                RaskobkiCollectionCard(
                    card, state, isNew, expanded, secret, websiteOnly,
                    onToggle = { opened = if (expanded) null else card.releaseId },
                    onOpen = { onOpen(card.releaseId, secret) },
                )
            }
        }
        if (secret) FloatingActionButton(
            onClick = { showImport = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 8.dp),
        ) { Icon(Icons.Filled.Add, stringResource(R.string.raskobki_add_link)) }
    }
    if (secret && showImport) {
        fun dismiss() {
            if (importing) return
            showImport = false
            url = ""
            importStatus = null
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(R.string.raskobki_add_link)) },
            text = {
                if (account == null) Text(stringResource(R.string.raskobki_secret_login))
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = url, onValueChange = { url = it; importStatus = null },
                        label = { Text(stringResource(R.string.raskobki_release_link_label)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(), enabled = !importing,
                    )
                    val message = when (importStatus) {
                        RaskobkiSecretImport.Invalid -> R.string.raskobki_link_invalid
                        RaskobkiSecretImport.Unavailable -> R.string.raskobki_link_unavailable
                        RaskobkiSecretImport.Failed -> R.string.raskobki_source_unavailable
                        RaskobkiSecretImport.SignIn -> R.string.raskobki_secret_login
                        else -> null
                    }
                    if (message != null) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                if (account == null) TextButton(onClick = { dismiss(); onSignIn() }) {
                    Text(stringResource(R.string.raskobki_sign_in))
                } else TextButton(
                    enabled = url.isNotBlank() && !importing,
                    onClick = {
                        importing = true
                        scope.launch {
                            val result = repository.importSecret(url.trim())
                            importing = false
                            importStatus = result
                            if (result is RaskobkiSecretImport.Added) {
                                opened = result.releaseId
                                dismiss()
                            }
                        }
                    },
                ) { Text(stringResource(if (importing) R.string.raskobki_loading_release else R.string.raskobki_add_release)) }
            },
            dismissButton = {
                TextButton(enabled = !importing, onClick = ::dismiss) { Text(stringResource(R.string.editor_close)) }
            },
        )
    }
}

@Composable
private fun RaskobkiCollectionCard(
    card: RaskobkiCatalogCard,
    state: RaskobkiState?,
    isNew: Boolean,
    expanded: Boolean,
    secret: Boolean,
    websiteOnly: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val repository = context.appContainer.raskobki
    val colors = MaterialTheme.colorScheme
    val updated = remember(card.releaseId, card.contentRevision) {
        !secret && repository.releaseUpdated(card.releaseId, null, card.contentRevision)
    }
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerLow) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!expanded) ReleaseArtwork(card.coverUrl, Modifier.size(82.dp), secret)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(card.partner.orEmpty(), color = colors.primary, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        if (isNew) Surface(color = colors.secondaryContainer, shape = RoundedCornerShape(20.dp)) {
                            Text(stringResource(R.string.raskobki_new_release), Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                        }
                        if (secret) Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    Text(card.title.ifBlank { stringResource(if (secret) R.string.raskobki_secret_title else R.string.raskobki_partner_release) },
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val until = card.endDay
                        val status = when {
                            state?.c == true -> stringResource(R.string.raskobki_found)
                            state != null -> stringResource(R.string.raskobki_in_progress)
                            until == null -> stringResource(R.string.raskobki_not_started)
                            until < raskobkiToday() -> stringResource(R.string.raskobki_archived)
                            else -> stringResource(R.string.raskobki_available_until,
                                until.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())))
                        }
                        Text(status, Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Text(state?.let { stringResource(R.string.raskobki_share_score, it.score) } ?: "— / 100",
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (expanded) {
                var retry by remember(card.releaseId) { mutableStateOf(0) }
                val preview by produceState<RaskobkiLoad?>(null, card.releaseId, card.contentRevision, websiteOnly, retry) {
                    value = null
                    if (websiteOnly) value = RaskobkiLoad.WebsiteMode
                    else {
                        repository.syncCatalog()
                        value = repository.loadRelease(card.releaseId, secret = secret)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider()
                    if (updated) Text(stringResource(R.string.raskobki_release_updated), color = colors.primary)
                    when (val load = preview) {
                        is RaskobkiLoad.Ready -> {
                            val puzzle = load.puzzle
                            ReleaseArtwork(puzzle.cardImage ?: card.coverUrl, Modifier.fillMaxWidth().height(116.dp), secret)
                            if (puzzle.cardText.isNotBlank()) Text(puzzle.cardText, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Text(puzzle.era, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(puzzle.region, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            }
                            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(when {
                                    state?.c == true -> R.string.raskobki_show_result
                                    state == null -> R.string.raskobki_start
                                    else -> R.string.raskobki_continue
                                }))
                            }
                        }
                        RaskobkiLoad.WebsiteMode -> repository.websiteFor(card.releaseId, null, secret)?.let { url ->
                            Button(onClick = { openRaskobkiLink(context, url) }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.raskobki_open_website))
                            }
                        }
                        RaskobkiLoad.OnlyOnSite -> Text(stringResource(R.string.raskobki_link_unavailable))
                        RaskobkiLoad.Failed -> {
                            Text(stringResource(R.string.raskobki_source_unavailable))
                            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.game_raskobki_retry)) }
                        }
                        null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseArtwork(url: String?, modifier: Modifier, secret: Boolean) {
    val context = LocalContext.current
    val safeUrl = url?.takeIf { it.startsWith(BuildConfig.RASKOBKI_ART_PREFIX) }
    Box(modifier.clip(RoundedCornerShape(12.dp)).then(
        if (secret) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier),
        contentAlignment = Alignment.Center) {
        if (safeUrl == null) Icon(if (secret) Icons.Outlined.Lock else Icons.Outlined.Style, null,
            tint = if (secret) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        else AsyncImage(
            model = remember(context, safeUrl) { ImageRequest.Builder(context).data(safeUrl).decoderFactory(SvgDecoder.Factory()).build() },
            contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
        )
    }
}
