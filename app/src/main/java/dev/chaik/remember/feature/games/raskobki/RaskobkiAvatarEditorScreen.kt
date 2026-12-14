package dev.chaik.remember.feature.games.raskobki

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiAvatarRenderer
import dev.chaik.remember.core.raskobki.RaskobkiAvatarSettings
import dev.chaik.remember.core.ui.components.ScreenScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data object RaskobkiAvatarEditorRoute : NavKey

@Composable
internal fun rememberRaskobkiAvatar(settings: RaskobkiAvatarSettings?, squareBackground: Boolean = false): String? {
    val renderer = LocalContext.current.appContainer.raskobki.avatarRenderer
    var png by remember(settings, squareBackground) { mutableStateOf<String?>(null) }
    LaunchedEffect(renderer, settings, squareBackground) {
        if (settings != null) {
            try {
                png = renderer.render(settings, squareBackground = squareBackground).png
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Инициалы остаются доступны для старых и неподдерживаемых профилей.
            }
        }
    }
    return png
}

@Composable
internal fun RaskobkiAvatarImage(
    png: String,
    modifier: Modifier = Modifier,
    description: String? = stringResource(R.string.raskobki_avatar_preview),
    shape: Shape = CircleShape,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val bitmap = remember(png) {
        val bytes = Base64.decode(png, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
    if (bitmap == null) return
    Image(
        bitmap = bitmap,
        contentDescription = description,
        modifier = modifier.clip(shape),
        contentScale = contentScale,
    )
}

@Composable
internal fun RaskobkiAvatarEditorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = context.appContainer.raskobki
    val account by repository.account.collectAsState()
    val session = repository.session()
    val renderer = repository.avatarRenderer
    val scope = rememberCoroutineScope()
    var ready by remember(session) { mutableStateOf<RaskobkiAvatarRenderer.Frame?>(null) }
    var draft by remember(session) { mutableStateOf<Map<String, Int>?>(null) }
    var png by remember(session) { mutableStateOf<String?>(null) }
    var categoryIndex by remember(session) { mutableIntStateOf(0) }
    var thumbnails by remember(session, categoryIndex) { mutableStateOf(emptyMap<Int, String>()) }
    var attempt by remember(session) { mutableIntStateOf(0) }
    var saving by remember(session) { mutableStateOf(false) }
    var error by remember(session) { mutableStateOf<Int?>(null) }
    var nicknameDialog by rememberSaveable(session.uid) { mutableStateOf(false) }
    var leaveDialog by remember(session) { mutableStateOf(false) }
    val settings = account?.avatar ?: RaskobkiAvatarSettings(null, null, emptyMap())

    LaunchedEffect(session, categoryIndex, draft, attempt, settings) {
        if (session.uid == null) return@LaunchedEffect
        try {
            val options = draft
            val updated = renderer.render(
                if (options == null) settings else settings.copy(options = options),
                categoryIndex = categoryIndex,
                includeCategories = ready == null,
            )
            if (options == null) {
                ready = ready?.copy(options = updated.options) ?: updated
            }
            png = updated.png
            thumbnails = updated.thumbnails
            if (error == R.string.raskobki_avatar_load_error) error = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            error = R.string.raskobki_avatar_load_error
        }
    }
    val frame = ready
    val options = draft ?: frame?.options.orEmpty()
    val category = frame?.categories?.getOrNull(categoryIndex)
    val colors = MaterialTheme.colorScheme
    val hasChanges = session.uid != null && draft != null && frame != null && options != frame.options

    fun requestBack() {
        if (saving) return
        if (hasChanges) leaveDialog = true else onBack()
    }

    fun saveAndClose() {
        if (!hasChanges || saving) return
        leaveDialog = false
        saving = true
        error = null
        scope.launch {
            try {
                repository.saveAvatar(session, options)
                onBack()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                error = R.string.raskobki_avatar_save_error
            } finally {
                saving = false
            }
        }
    }

    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = hasChanges || saving,
        onBackCompleted = ::requestBack,
    )
    ScreenScaffold(
        title = stringResource(R.string.raskobki_profile_edit),
        onBack = ::requestBack,
        actions = {
            IconButton(onClick = ::saveAndClose, enabled = hasChanges && !saving) {
                Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.action_save))
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.surfaceContainerLow).padding(padding)) {
            AvatarEditorLayout(
                viewportHeight = maxHeight,
                header = {
                    Column(
                        Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AvatarNickname(account?.name, enabled = session.uid != null && !saving) {
                            nicknameDialog = true
                        }
                        if (saving || (frame == null && error == null && session.uid != null)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                },
                preview = { AvatarPreview(png, Modifier.padding(horizontal = 16.dp)) },
                controls = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (frame != null && category != null) {
                            AvatarCategoryStrip(frame.categories, categoryIndex, enabled = !saving) {
                                categoryIndex = it
                            }
                            key(category.key) {
                                AvatarOptionStrip(
                                    category, thumbnails, options[category.key], enabled = !saving,
                                ) {
                                    if (options[category.key] != it) {
                                        val updatedOptions = options + (category.key to it)
                                        draft = updatedOptions.takeUnless { it == frame.options }
                                        error = null
                                    }
                                }
                            }
                        }
                        error?.let {
                            Column(Modifier.padding(horizontal = 16.dp)) {
                                Text(stringResource(it), color = colors.error)
                                if (it == R.string.raskobki_avatar_load_error) {
                                    TextButton(onClick = { error = null; attempt++ }) {
                                        Text(stringResource(R.string.game_raskobki_retry))
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
    }
    if (leaveDialog) {
        AlertDialog(
            onDismissRequest = { leaveDialog = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.raskobki_avatar_save_changes), Modifier.weight(1f))
                    IconButton(onClick = { leaveDialog = false }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.editor_close))
                    }
                }
            },
            text = { Text(stringResource(R.string.raskobki_avatar_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = ::saveAndClose) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    leaveDialog = false
                    onBack()
                }) { Text(stringResource(R.string.raskobki_avatar_discard_changes)) }
            },
        )
    }
    if (nicknameDialog && session.uid != null) {
        AlertDialog(
            onDismissRequest = { nicknameDialog = false },
            title = { Text(stringResource(R.string.raskobki_profile_edit_nickname)) },
            text = { Text(stringResource(R.string.raskobki_name_on_site)) },
            confirmButton = {
                TextButton(onClick = {
                    nicknameDialog = false
                    openRaskobkiSite(context)
                }) { Text(stringResource(R.string.raskobki_open_site)) }
            },
            dismissButton = {
                TextButton(onClick = { nicknameDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun AvatarNickname(name: String?, enabled: Boolean, onEdit: () -> Unit) {
    ProfileCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.profile_nickname),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    name ?: stringResource(R.string.raskobki_no_name),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalIconButton(onClick = onEdit, enabled = enabled) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.raskobki_profile_edit_nickname))
            }
        }
    }
}

@Composable
private fun AvatarCategoryStrip(
    categories: List<RaskobkiAvatarRenderer.Category>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ProfileHeading(R.string.raskobki_avatar_categories, Modifier.padding(horizontal = 16.dp))
        Row(
            Modifier.fillMaxWidth().selectableGroup().horizontalScroll(scroll).padding(horizontal = 16.dp),
        ) {
            categories.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                Column(
                    Modifier.selectable(selected = selected, enabled = enabled, role = Role.Tab) {
                        onSelect(index)
                    }.heightIn(min = 40.dp).padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        item.label,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    )
                    Box(
                        Modifier.size(width = 36.dp, height = 3.dp).background(
                            if (selected) colors.primary else Color.Transparent,
                            CircleShape,
                        ),
                    )
                }
            }
        }
        AvatarScrollIndicator(scroll.scrollIndicatorState)
    }
}

@Composable
private fun AvatarOptionStrip(
    category: RaskobkiAvatarRenderer.Category,
    thumbnails: Map<Int, String>,
    selectedIndex: Int?,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val state = rememberLazyListState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            category.label,
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            state = state,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(category.items, key = { it.index }) { option ->
                AvatarOptionCard(
                    option,
                    png = thumbnails[option.index],
                    selected = selectedIndex == option.index,
                    enabled = enabled,
                ) { onSelect(option.index) }
            }
        }
        AvatarScrollIndicator(state.scrollIndicatorState)
    }
}

@Composable
private fun AvatarEditorLayout(
    viewportHeight: Dp,
    header: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    val captionLineHeight = MaterialTheme.typography.labelMedium.lineHeight
    Layout(
        content = {
            header()
            preview()
            controls()
        },
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0)
        val headerPlaceable = measurables[0].measure(childConstraints)
        val controlsPlaceable = measurables[2].measure(childConstraints)
        val gap = 12.dp.roundToPx()
        val fixedHeight = headerPlaceable.height + controlsPlaceable.height + gap * 2
        val minPreviewHeight = 76.dp.roundToPx() + captionLineHeight.roundToPx()
        val previewHeight = (viewportHeight.roundToPx() - 2 * 10.dp.roundToPx() - fixedHeight)
            .coerceAtLeast(minPreviewHeight)
        val previewPlaceable = measurables[1].measure(
            childConstraints.copy(minHeight = previewHeight, maxHeight = previewHeight),
        )
        layout(constraints.maxWidth, fixedHeight + previewHeight) {
            headerPlaceable.placeRelative(0, 0)
            previewPlaceable.placeRelative(0, headerPlaceable.height + gap)
            controlsPlaceable.placeRelative(0, headerPlaceable.height + gap + previewHeight + gap)
        }
    }
}

@Composable
private fun AvatarScrollIndicator(state: ScrollIndicatorState?) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val thumb = MaterialTheme.colorScheme.outline
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp).drawBehind {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = radius)
            val content = state?.contentSize ?: return@drawBehind
            val viewport = state.viewportSize
            if (content == Int.MAX_VALUE || viewport <= 0 || content <= viewport) return@drawBehind
            val thumbWidth = (size.width * viewport / content).coerceIn(12.dp.toPx().coerceAtMost(size.width), size.width)
            val fraction = (state.scrollOffset.toFloat() / (content - viewport)).coerceIn(0f, 1f)
            val position = if (layoutDirection == LayoutDirection.Ltr) fraction else 1f - fraction
            drawRoundRect(
                color = thumb,
                topLeft = Offset((size.width - thumbWidth) * position, 0f),
                size = Size(thumbWidth, size.height),
                cornerRadius = radius,
            )
        },
    )
}

@Composable
private fun AvatarPreview(png: String?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surfaceContainerHighest,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val portraitSize = minOf(maxHeight, (maxWidth - 80.dp).coerceAtLeast(0.dp), 240.dp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("[", style = MaterialTheme.typography.displaySmall, color = colors.outline)
                    Box(Modifier.size(portraitSize)) {
                        if (png != null) RaskobkiAvatarImage(png, Modifier.fillMaxSize(), shape = RoundedCornerShape(24.dp))
                    }
                    Text("]", style = MaterialTheme.typography.displaySmall, color = colors.outline)
                }
            }
            Text(stringResource(R.string.raskobki_avatar_live_preview), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun AvatarOptionCard(
    option: RaskobkiAvatarRenderer.Option,
    png: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val swatch = option.color?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
    Surface(
        modifier = Modifier.width(102.dp).clip(shape).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        shape = shape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Box {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 124.dp).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    if (swatch != null) {
                        Box(Modifier.size(45.dp).background(swatch, CircleShape))
                    } else if (png != null) {
                        RaskobkiAvatarImage(png, Modifier.fillMaxSize(), description = null, shape = RoundedCornerShape(12.dp))
                    }
                }
                Text(
                    option.label,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(5.dp).size(21.dp).background(colors.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.onPrimary)
                }
            }
        }
    }
}
