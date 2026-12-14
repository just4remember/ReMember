package dev.chaik.remember.core.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.chaik.remember.core.data.StreakPause
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.serialization.json.Json

/** Настройки в SharedPreferences: читаются мгновенно при запуске, до открытия базы. */
class AppSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    val settings: StateFlow<AppSettings> = state.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value)
        if (next == state.value) return
        write(next)
        state.value = next
    }

    private fun read(): AppSettings {
        val d = AppSettings()
        val legacyTimer = if (prefs.getBoolean("raskobki_timer", true)) RaskobkiTimerMode.ALWAYS else RaskobkiTimerMode.HIDDEN
        return AppSettings(
            nickname = prefs.getString("nickname", d.nickname).orEmpty(),
            currency = prefs.getString("currency", d.currency) ?: d.currency,
            firstDayOfWeek = prefs.getInt("first_day", 0).takeIf { it in 1..7 }?.let(DayOfWeek::of) ?: d.firstDayOfWeek,
            theme = enumOr(prefs.getString("theme", null), d.theme),
            accent = enumOr(prefs.getString("accent", null), d.accent),
            customAccent = prefs.getLong("custom_accent", d.customAccent),
            customThemeBackground = prefs.getLong("custom_theme_background", d.customThemeBackground),
            customThemeText = prefs.getLong("custom_theme_text", -1L).takeIf { it >= 0L },
            customThemeAccent = enumOr(prefs.getString("custom_theme_accent", null), d.customThemeAccent),
            customThemeAccentColor = prefs.getLong("custom_theme_accent_color", d.customThemeAccentColor),
            savedThemes = prefs.getString("saved_themes", null)?.let { encoded ->
                runCatching { themeJson.decodeFromString<List<SavedTheme>>(encoded) }.getOrNull()
            }.orEmpty(),
            selectedSavedThemeId = prefs.getString("selected_saved_theme_id", null),
            leftHanded = prefs.getBoolean("left_handed", d.leftHanded),
            backSwipe = enumOr(prefs.getString("back_swipe", null), d.backSwipe),
            spoilerStyle = enumOr(prefs.getString("spoiler_style", null), d.spoilerStyle),
            timePicker = enumOr(prefs.getString("time_picker", null), d.timePicker),
            font = enumOr(prefs.getString("font", null), d.font),
            welcome = prefs.getBoolean("welcome", d.welcome),
            welcomeMillis = prefs.getInt("welcome_millis", d.welcomeMillis).coerceIn(WELCOME_MIN, WELCOME_MAX),
            islandTabs = list("island_tabs"),
            moreOrder = list("more_order"),
            todayAutoMode = prefs.getBoolean("today_auto_mode", d.todayAutoMode),
            dayStartMinutes = prefs.getInt("day_start_minutes", d.dayStartMinutes).takeIf { it in DayStartOptions } ?: d.dayStartMinutes,
            dayPickerList = prefs.getBoolean("day_picker_list", d.dayPickerList),
            haptics = prefs.getBoolean("haptics", d.haptics),
            gameHaptics = prefs.getBoolean("game_haptics", d.gameHaptics),
            notesByEdit = prefs.getBoolean("notes_by_edit", d.notesByEdit),
            // Раньше был только переключатель «по изменению» — из него и берём, пока порядок не выбран
            notesOrder = prefs.getString("notes_order", null)?.let { name -> NotesOrder.entries.firstOrNull { it.name == name } }
                ?: if (prefs.getBoolean("notes_by_edit", d.notesByEdit)) NotesOrder.EDITED else NotesOrder.CREATED,
            notesShowPhotos = prefs.getBoolean("notes_show_photos", d.notesShowPhotos),
            tasksClearDraft = prefs.getBoolean("tasks_clear_draft", d.tasksClearDraft),
            disabledPages = list("disabled_pages"),
            sleepGuess = prefs.getBoolean("sleep_guess", d.sleepGuess),
            stepsGoalCheckMinutes = prefs.getInt("steps_goal_check", d.stepsGoalCheckMinutes).takeIf { it in StepsCheckOptions } ?: d.stepsGoalCheckMinutes,
            t9Undo = prefs.getBoolean("t9_undo", d.t9Undo),
            t9Line = enumOr(prefs.getString("t9_line", null), d.t9Line),
            t9LineWidth = prefs.getInt("t9_line_width", d.t9LineWidth).coerceIn(T9_WIDTH_MIN, T9_WIDTH_MAX),
            t9LineAlpha = prefs.getInt("t9_line_alpha", d.t9LineAlpha).coerceIn(T9_ALPHA_MIN, 100),
            paragraphIndent = prefs.getInt("paragraph_indent", d.paragraphIndent).coerceIn(0, INDENT_MAX),
            paragraphGap = prefs.getInt("paragraph_gap", d.paragraphGap).coerceIn(0, GAP_MAX),
            showMarkup = prefs.getBoolean("show_markup", d.showMarkup),
            editorTools = list("editor_tools"),
            streak = prefs.getBoolean("streak", d.streak),
            streakSpare = prefs.getBoolean("streak_spare", d.streakSpare),
            streakPauses = list("streak_pauses").mapNotNull(::parsePause),
            raskobkiStreak = prefs.getBoolean("raskobki_streak", d.raskobkiStreak),
            raskobkiTimer = enumOr(prefs.getString("raskobki_timer_mode", null), legacyTimer),
            raskobkiResults = prefs.getBoolean("raskobki_results", d.raskobkiResults),
        )
    }

    private fun write(s: AppSettings) = prefs.edit {
        putString("nickname", s.nickname)
        remove("gender") // пол больше не спрашиваем — старое значение убираем
        putString("currency", s.currency)
        putInt("first_day", s.firstDayOfWeek.value)
        putString("theme", s.theme.name)
        putString("accent", s.accent.name)
        putLong("custom_accent", s.customAccent)
        putLong("custom_theme_background", s.customThemeBackground)
        val customText = s.customThemeText
        if (customText == null) remove("custom_theme_text") else putLong("custom_theme_text", customText)
        putString("custom_theme_accent", s.customThemeAccent.name)
        putLong("custom_theme_accent_color", s.customThemeAccentColor)
        putString("saved_themes", themeJson.encodeToString(s.savedThemes))
        putString("selected_saved_theme_id", s.selectedSavedThemeId)
        putBoolean("left_handed", s.leftHanded)
        putString("back_swipe", s.backSwipe.name)
        putString("spoiler_style", s.spoilerStyle.name)
        putString("time_picker", s.timePicker.name)
        putString("font", s.font.name)
        putBoolean("welcome", s.welcome)
        putInt("welcome_millis", s.welcomeMillis)
        putString("island_tabs", s.islandTabs.joinToString(","))
        putString("more_order", s.moreOrder.joinToString(","))
        putBoolean("today_auto_mode", s.todayAutoMode)
        putInt("day_start_minutes", s.dayStartMinutes)
        putBoolean("day_picker_list", s.dayPickerList)
        putBoolean("haptics", s.haptics)
        putBoolean("game_haptics", s.gameHaptics)
        putBoolean("notes_by_edit", s.notesByEdit)
        putString("notes_order", s.notesOrder.name)
        putBoolean("notes_show_photos", s.notesShowPhotos)
        putBoolean("tasks_clear_draft", s.tasksClearDraft)
        putString("disabled_pages", s.disabledPages.joinToString(","))
        putBoolean("sleep_guess", s.sleepGuess)
        putInt("steps_goal_check", s.stepsGoalCheckMinutes)
        putBoolean("t9_undo", s.t9Undo)
        putString("t9_line", s.t9Line.name)
        putInt("t9_line_width", s.t9LineWidth)
        putInt("t9_line_alpha", s.t9LineAlpha)
        putInt("paragraph_indent", s.paragraphIndent)
        putInt("paragraph_gap", s.paragraphGap)
        putBoolean("show_markup", s.showMarkup)
        putString("editor_tools", s.editorTools.joinToString(","))
        putBoolean("streak", s.streak)
        putBoolean("streak_spare", s.streakSpare)
        putString("streak_pauses", s.streakPauses.joinToString(",") { "${it.start}_${it.end}" })
        putBoolean("raskobki_streak", s.raskobkiStreak)
        putString("raskobki_timer_mode", s.raskobkiTimer.name)
        putBoolean("raskobki_results", s.raskobkiResults)
    }

    /** «2026-11-08_2026-11-15» — пауза; битая запись пропускается. */
    private fun parsePause(text: String): StreakPause? = runCatching {
        val (start, end) = text.split('_')
        StreakPause(LocalDate.parse(start), LocalDate.parse(end)).takeIf { !it.end.isBefore(it.start) }
    }.getOrNull()

    private fun list(key: String): List<String> =
        prefs.getString(key, null).orEmpty().split(',').filter { it.isNotBlank() }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private companion object {
        const val PREFS = "settings"
        val themeJson = Json { ignoreUnknownKeys = true }
    }
}
