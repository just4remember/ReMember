package dev.chaik.remember.feature.settings.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.settings.LocalAppSettings
import dev.chaik.remember.core.settings.SavedTheme
import dev.chaik.remember.core.settings.ThemeMode
import dev.chaik.remember.core.ui.theme.appColorScheme
import dev.chaik.remember.core.ui.theme.customBackgroundScheme
import dev.chaik.remember.core.ui.theme.isDarkTheme
import dev.chaik.remember.feature.settings.SettingsDropdown
import dev.chaik.remember.feature.settings.SettingsGroupTitle
import java.util.UUID

private enum class ThemeColor { BACKGROUND, TEXT }

private data class ThemeOption(val mode: ThemeMode, val saved: SavedTheme? = null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeSettings() {
    val store = LocalContext.current.appContainer.settings
    val settings = LocalAppSettings.current
    var pickingColor by rememberSaveable { mutableStateOf<ThemeColor?>(null) }
    var namingTheme by rememberSaveable { mutableStateOf(false) }
    var deletingTheme by remember { mutableStateOf<SavedTheme?>(null) }

    val lightGroup = stringResource(R.string.appearance_theme_group_light)
    val darkGroup = stringResource(R.string.appearance_theme_group_dark)
    val savedGroup = stringResource(R.string.appearance_theme_group_saved)
    val builtInOptions = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.appearance_theme_system),
        ThemeMode.CUSTOM to stringResource(R.string.appearance_theme_custom),
        ThemeMode.LIGHT to stringResource(R.string.appearance_theme_light),
        ThemeMode.SOLARIZED_LIGHT to stringResource(R.string.appearance_theme_solarized_light),
        ThemeMode.TOKYO_NIGHT_LIGHT to stringResource(R.string.appearance_theme_tokyo_night_light),
        ThemeMode.DARK to stringResource(R.string.appearance_theme_dark),
        ThemeMode.AMOLED to stringResource(R.string.appearance_theme_amoled),
        ThemeMode.ONE_DARK to stringResource(R.string.appearance_theme_one_dark),
        ThemeMode.NIGHT_OWL to stringResource(R.string.appearance_theme_night_owl),
    ).map { (mode, label) -> ThemeOption(mode) to label }
    val savedOptions = settings.savedThemes.map { ThemeOption(ThemeMode.CUSTOM, it) to it.name }

    SettingsGroupTitle(stringResource(R.string.appearance_theme))
    SettingsDropdown(
        selected = ThemeOption(settings.theme, settings.selectedSavedTheme),
        options = builtInOptions + savedOptions,
        onSelect = { option ->
            store.update { it.copy(theme = option.mode, selectedSavedThemeId = option.saved?.id) }
        },
        groupTitle = { option ->
            when {
                option.mode == ThemeMode.LIGHT -> lightGroup
                option.mode == ThemeMode.DARK -> darkGroup
                option.saved != null && option.saved == settings.savedThemes.firstOrNull() -> savedGroup
                else -> null
            }
        },
        menuModifier = Modifier.heightIn(max = 360.dp),
        itemScheme = { option ->
            val preview = settings.copy(theme = option.mode, selectedSavedThemeId = option.saved?.id)
            appColorScheme(preview, isDarkTheme(preview))
        },
        removeItem = { option -> option.saved?.let { theme -> { deletingTheme = theme } } },
    )

    if (settings.theme == ThemeMode.CUSTOM && settings.selectedSavedTheme == null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeColorButton(
                stringResource(R.string.appearance_theme_background),
                MaterialTheme.colorScheme.background,
                onClick = { pickingColor = ThemeColor.BACKGROUND },
            )
            ThemeColorButton(
                stringResource(R.string.appearance_theme_text),
                MaterialTheme.colorScheme.onBackground,
                onClick = { pickingColor = ThemeColor.TEXT },
            )
            if (settings.customThemeText != null) {
                FilledTonalButton(onClick = { store.update { it.copy(customThemeText = null) } }) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.appearance_theme_text_auto), Modifier.padding(start = 8.dp))
                }
            }
        }
        Button(onClick = { namingTheme = true }) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.appearance_theme_save), Modifier.padding(start = 8.dp))
        }
    }

    val themeColor = pickingColor
    if (themeColor != null) {
        val editingText = themeColor == ThemeColor.TEXT
        val background = Color(settings.customThemeBackground)
        val textColor = settings.customThemeText?.let(::Color)
        val accentColor = settings.customThemeAccentArgb?.let(::Color)
        val initialText = settings.customThemeText ?: (MaterialTheme.colorScheme.onBackground.toArgb().toLong() and 0xFFFFFFFFL)
        ColorPickerDialog(
            initial = if (editingText) initialText else settings.customThemeBackground,
            title = stringResource(if (editingText) R.string.appearance_theme_text else R.string.appearance_theme_background),
            minLightness = 0f,
            maxLightness = 1f,
            onPick = { argb ->
                store.update {
                    if (editingText) it.copy(customThemeText = argb)
                    else it.copy(theme = ThemeMode.CUSTOM, customThemeBackground = argb, selectedSavedThemeId = null)
                }
                pickingColor = null
            },
            onDismiss = { pickingColor = null },
            preview = { color ->
                if (editingText) ThemePreview(background, color, accentColor)
                else ThemePreview(color, textColor, accentColor)
            },
        )
    }

    if (namingTheme) {
        ThemeNameDialog(
            onSave = { name ->
                val id = UUID.randomUUID().toString()
                store.update {
                    val saved = SavedTheme(id, name, it.customThemeBackground, it.customThemeText, it.customThemeAccentArgb)
                    it.copy(savedThemes = it.savedThemes + saved, selectedSavedThemeId = id)
                }
                namingTheme = false
            },
            onDismiss = { namingTheme = false },
        )
    }

    deletingTheme?.let { theme ->
        AlertDialog(
            onDismissRequest = { deletingTheme = null },
            title = { Text(stringResource(R.string.appearance_theme_delete_title)) },
            text = { Text(stringResource(R.string.appearance_theme_delete_message, theme.name)) },
            confirmButton = {
                TextButton(onClick = {
                    store.update {
                        it.copy(
                            savedThemes = it.savedThemes.filterNot { saved -> saved.id == theme.id },
                            selectedSavedThemeId = it.selectedSavedThemeId?.takeUnless { id -> id == theme.id },
                        )
                    }
                    deletingTheme = null
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingTheme = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun ThemeNameDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.appearance_theme_save)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.appearance_theme_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ThemeColorButton(label: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Box(
            Modifier
                .size(20.dp)
                .background(color, CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        Text(label, Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ThemePreview(background: Color, textColor: Color?, accentColor: Color?) {
    val scheme = remember(background, textColor, accentColor) {
        customBackgroundScheme(background, textColor, accentColor)
    }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(scheme.background, shape)
            .border(1.dp, scheme.outline, shape)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.appearance_theme_preview_card),
            color = scheme.onSurface,
            modifier = Modifier.weight(1f).background(scheme.surfaceContainerHigh, shape).padding(8.dp),
        )
        Text(
            text = stringResource(R.string.appearance_theme_preview_button),
            color = scheme.onPrimary,
            modifier = Modifier.background(scheme.primary, shape).padding(8.dp),
        )
    }
    if (textColor != null && textColor != scheme.onBackground) {
        Text(
            text = stringResource(R.string.appearance_theme_text_contrast),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
