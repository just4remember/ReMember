package dev.chaik.remember.core.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chaik.remember.core.settings.AccentColor
import dev.chaik.remember.core.settings.AppSettingsStore
import dev.chaik.remember.core.settings.SavedTheme
import dev.chaik.remember.core.settings.ThemeMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SavedThemeBackupTest {
    @Test
    fun savedThemesAndSelectionRoundTripThroughSettingsBackup() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val source = IsolatedPreferences(base)
        val destination = IsolatedPreferences(base)
        try {
            val dark = SavedTheme("dark", "Ночь, «синяя»", 0xFF202A40, 0xFFFBF8CC, 0xFFB6CAFF)
            val light = SavedTheme("light", "Светлая", 0xFFFFF1E0)
            val draft = 0xFF102030
            val store = AppSettingsStore(source)
            store.update {
                it.copy(
                    theme = ThemeMode.CUSTOM,
                    customThemeBackground = draft,
                    customThemeText = 0xFFEEDDFF,
                    customThemeAccent = AccentColor.CUSTOM,
                    customThemeAccentColor = 0xFF2F80ED,
                    savedThemes = listOf(dark, light),
                    selectedSavedThemeId = light.id,
                )
            }
            store.update { it.withAccent(AccentColor.GREEN) }
            assertEquals(AccentColor.GREEN.argb, store.settings.value.selectedSavedTheme?.accent)
            store.update { it.withAccent(AccentColor.WALLPAPER) }
            assertNull(store.settings.value.selectedSavedTheme?.accent)
            val editedLight = light.copy(accent = 0xFF895030)
            store.update { it.withAccent(AccentColor.CUSTOM, editedLight.accent) }
            val snapshot = Json.parseToJsonElement(BackupSettings.export(source)).jsonObject
            // Язык приложения общий для процесса телефона. Здесь проверяем только файлы настроек.
            BackupSettings.restore(destination, JsonObject(snapshot - "language").toString())

            val restored = AppSettingsStore(destination).settings.value
            assertEquals(listOf(dark, editedLight), restored.savedThemes)
            assertEquals(editedLight, restored.selectedSavedTheme)
            assertEquals(draft, restored.customThemeBackground)
            assertEquals(0xFFEEDDFFL, restored.customThemeText)
            assertEquals(AccentColor.CUSTOM, restored.customThemeAccent)
            assertEquals(0xFF2F80EDL, restored.customThemeAccentArgb)
        } finally {
            source.clear()
            destination.clear()
        }
    }

    private class IsolatedPreferences(base: Context) : ContextWrapper(base) {
        private val prefix = "saved-theme-test-${UUID.randomUUID()}-"
        private val files = mutableSetOf<String>()

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val file = prefix + name
            files.add(file)
            return super.getSharedPreferences(file, mode)
        }

        override fun createDeviceProtectedStorageContext(): Context = this

        fun clear() {
            files.forEach(baseContext::deleteSharedPreferences)
        }
    }
}
