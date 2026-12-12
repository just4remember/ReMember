package dev.chaik.remember.feature.games.raskobki

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RaskobkiAvatarEditorScreen(onBack: () -> Unit) {
    val repository = LocalContext.current.appContainer.raskobki
    val account by repository.account.collectAsState()
    val session = repository.session()
    val renderer = repository.avatarRenderer
    val scope = rememberCoroutineScope()
    val current = account
    var ready by remember(session) { mutableStateOf<RaskobkiAvatarRenderer.Frame?>(null) }
    var draft by remember(session) { mutableStateOf<Map<String, Int>?>(null) }
    var png by remember(session) { mutableStateOf<String?>(null) }
    var categoryIndex by remember(session) { mutableIntStateOf(0) }
    var thumbnails by remember(session, categoryIndex) { mutableStateOf(emptyMap<Int, String>()) }
    var attempt by remember(session) { mutableIntStateOf(0) }
    var saving by remember(session) { mutableStateOf(false) }
    var error by remember(session) { mutableStateOf<Int?>(null) }
    val settings = current?.avatar ?: RaskobkiAvatarSettings(null, null, emptyMap())

    LaunchedEffect(session, categoryIndex, draft, attempt, settings) {
        if (session.uid == null) return@LaunchedEffect
        try {
            val options = draft
            val updated = renderer.render(
                if (options == null) settings else settings.copy(options = options),
                categoryIndex = categoryIndex,
                includeCategories = ready == null,
            )
            if (ready == null) ready = updated
            png = updated.png
            thumbnails = updated.thumbnails
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            error = R.string.raskobki_avatar_load_error
        }
    }
    ScreenScaffold(title = stringResource(R.string.raskobki_avatar_edit), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val frame = ready
            val options = draft ?: frame?.options.orEmpty()
            val category = frame?.categories?.getOrNull(categoryIndex)
            if (frame == null && error == null && current != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            png?.let {
                RaskobkiAvatarImage(it, Modifier.align(Alignment.CenterHorizontally).size(144.dp))
            }
            if (frame != null && category != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    frame.categories.forEachIndexed { index, item ->
                        FilterChip(
                            selected = index == categoryIndex,
                            onClick = { categoryIndex = index },
                            label = { Text(item.label) },
                            enabled = !saving,
                        )
                    }
                }
                Text(category.label, style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    category.items.forEach { option ->
                        val color = option.color?.let {
                            runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull()
                        }
                        FilterChip(
                            selected = options[category.key] == option.index,
                            onClick = {
                                draft = options + (category.key to option.index)
                                error = null
                            },
                            label = { Text(option.label) },
                            leadingIcon = {
                                if (color != null) {
                                    Box(Modifier.size(20.dp).background(color, CircleShape))
                                } else {
                                    thumbnails[option.index]?.let {
                                        RaskobkiAvatarImage(it, Modifier.size(28.dp), description = null)
                                    }
                                }
                            },
                            enabled = !saving,
                        )
                    }
                }
                Button(
                    onClick = {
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
                    },
                    enabled = !saving && options != frame.options,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.action_save)) }
            }
            error?.let {
                Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                if (it == R.string.raskobki_avatar_load_error) {
                    TextButton(onClick = { error = null; attempt++ }) {
                        Text(stringResource(R.string.game_raskobki_retry))
                    }
                }
            }
        }
    }
}
