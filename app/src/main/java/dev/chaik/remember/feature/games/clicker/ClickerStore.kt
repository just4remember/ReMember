package dev.chaik.remember.feature.games.clicker

import android.content.Context
import dev.chaik.remember.core.database.dao.GameDao
import dev.chaik.remember.core.database.entity.ClickerSaveEntity
import dev.chaik.remember.feature.games.clicker.engine.ClickerCatalog
import dev.chaik.remember.feature.games.clicker.engine.ClickerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Каталог карточек и сохранение игры в базе.
 * База зашифрована и целиком попадает в резервную копию — вместе с ней и прогресс.
 */
class ClickerStore(private val context: Context, private val dao: GameDao) {
    private val remoteCatalog = RemoteClickerCatalog(context)

    // NaN в энергии — «полная шкала у нового игрока»
    private val json = Json {
        allowSpecialFloatingPointValues = true
        ignoreUnknownKeys = true
    }

    /** Сохранённое состояние и когда сохранено (мс Unix). */
    class Save(val state: ClickerState, val savedAt: Long)

    suspend fun catalog(): ClickerCatalog = withContext(Dispatchers.IO) {
        remoteCatalog.cached()
            ?: ClickerCatalog.parse(context.assets.open(CATALOG).bufferedReader().use { it.readText() })
    }

    internal suspend fun refreshCatalog(): ClickerCatalogRefresh = remoteCatalog.refresh()

    /** null — игры ещё не было (или сохранение не читается). */
    suspend fun load(): Save? = dao.clicker()?.let { row ->
        runCatching { Save(json.decodeFromString(ClickerState.serializer(), row.state), row.savedAt) }.getOrNull()
    }

    suspend fun save(state: ClickerState, at: Long) {
        dao.saveClicker(ClickerSaveEntity(state = json.encodeToString(ClickerState.serializer(), state), savedAt = at))
    }

    suspend fun reset() = dao.deleteClicker()

    /** Отладка: запомнить состояние игры отдельно от сохранения (и от резервной копии дневника). */
    suspend fun saveSnapshot(state: ClickerState, at: Long) {
        dao.saveClicker(ClickerSaveEntity(id = SNAPSHOT_ID, state = json.encodeToString(ClickerState.serializer(), state), savedAt = at))
    }

    suspend fun loadSnapshot(): Save? = dao.clickerSnapshot()?.let { row ->
        runCatching { Save(json.decodeFromString(ClickerState.serializer(), row.state), row.savedAt) }.getOrNull()
    }

    private companion object {
        const val CATALOG = "clicker/cards.json"
        const val SNAPSHOT_ID = 2
    }
}
