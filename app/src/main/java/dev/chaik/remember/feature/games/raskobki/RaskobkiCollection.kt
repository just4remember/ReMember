package dev.chaik.remember.feature.games.raskobki

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.abs
import kotlin.math.roundToInt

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
    pagePosition: () -> Float,
    isPaging: Boolean,
    newDaily: Boolean,
    newPartners: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (RaskobkiSection) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        shadowElevation = 4.dp,
    ) {
        BoxWithConstraints {
            val tabWidth = maxWidth / RaskobkiSection.entries.size
            val indicatorWidth = 32.dp
            Row(Modifier.fillMaxWidth()) {
                RaskobkiSection.entries.forEach { item ->
                    val active = item == section
                    val emphasis by animateFloatAsState(
                        targetValue = (1f - abs(pagePosition() - item.ordinal)).coerceIn(0f, 1f),
                        animationSpec = if (isPaging) snap() else tween(160),
                        label = "raskobkiTabEmphasis",
                    )
                    Box(
                        Modifier.weight(1f).heightIn(min = 54.dp)
                            .semantics { selected = active }
                            .clickable(role = Role.Tab) { onSelect(item) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(item.label),
                            Modifier.padding(horizontal = 3.dp, vertical = 9.dp)
                                .graphicsLayer {
                                    scaleX = (13f + 2f * emphasis) / 15f
                                    scaleY = scaleX
                                },
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge,
                            fontSize = 15.sp,
                            color = lerp(colors.onSurfaceVariant, colors.onSurface, emphasis),
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (item == RaskobkiSection.Daily && newDaily || item == RaskobkiSection.Partners && newPartners) {
                            Box(Modifier.matchParentSize().padding(top = 1.dp), contentAlignment = Alignment.TopCenter) {
                                Text(stringResource(R.string.raskobki_new_release), color = colors.onSurface,
                                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            Box(
                Modifier.align(Alignment.BottomStart)
                    .offset {
                        val center = tabWidth.toPx() * (pagePosition() + 0.5f)
                        IntOffset((center - indicatorWidth.toPx() / 2f).roundToInt(), 0)
                    }
                    .size(width = indicatorWidth, height = 3.dp)
                    .background(colors.onSurface, RoundedCornerShape(2.dp)),
            )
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = if (secret) 72.dp else 6.dp)) {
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
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 8.dp),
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
                    Text(stringResource(R.string.raskobki_secret_link_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerLow, shadowElevation = 4.dp) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReleaseArtwork(card.coverUrl, Modifier.size(82.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(card.partner.orEmpty(), color = colors.onSurface, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        if (isNew) Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(20.dp)) {
                            Text(stringResource(R.string.raskobki_new_release), Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                color = colors.onSurface, style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                        }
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
                val preview by produceState<RaskobkiLoad?>(null, card.releaseId, websiteOnly, retry) {
                    value = null
                    if (websiteOnly) value = RaskobkiLoad.WebsiteMode
                    else value = repository.loadRelease(card.releaseId, secret = secret)
                }
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider()
                    when (val load = preview) {
                        is RaskobkiLoad.Ready -> {
                            val puzzle = load.puzzle
                            if (puzzle.cardText.isNotBlank()) Text(puzzle.cardText, style = MaterialTheme.typography.bodyMedium)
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
                        null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(24.dp), color = colors.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseArtwork(url: String?, modifier: Modifier) {
    val context = LocalContext.current
    val safeUrl = url?.takeIf { it.startsWith(BuildConfig.RASKOBKI_ART_PREFIX) }
    Box(modifier.clip(RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center) {
        if (safeUrl == null) Icon(Icons.Outlined.Style, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        else AsyncImage(
            model = remember(context, safeUrl) { ImageRequest.Builder(context).data(safeUrl).decoderFactory(SvgDecoder.Factory()).build() },
            contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
        )
    }
}
