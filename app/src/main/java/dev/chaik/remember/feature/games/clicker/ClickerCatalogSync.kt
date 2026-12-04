package dev.chaik.remember.feature.games.clicker

import dev.chaik.remember.feature.games.clicker.engine.ClickerCatalog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val MAX_COSMO_CATALOG_BYTES = 1024 * 1024

internal data class ClickerCatalogSyncBase(val body: String, val version: Int, val sha256: String)

internal data class ClickerCatalogUpdate(val body: String, val catalog: ClickerCatalog, val sha256: String)

@Serializable
private data class SyncResponse(
    val version: Int,
    val sha256: String,
    val catalog: JsonObject? = null,
    val delta: CardsDelta? = null,
)

@Serializable
private data class CardsDelta(
    val fromVersion: Int,
    val fromSha256: String,
    val upsertCards: List<JsonObject>,
    val deletedCardIds: List<String>,
    val cardOrder: List<String>? = null,
)

private val syncJson = Json { ignoreUnknownKeys = true }
private val sha256Pattern = Regex("[a-f0-9]{64}")

internal fun decodeClickerCatalogSync(body: String, base: ClickerCatalogSyncBase?): ClickerCatalogUpdate {
    val response = syncJson.decodeFromString<SyncResponse>(body)
    require(response.sha256.matches(sha256Pattern) && ((response.catalog == null) != (response.delta == null)))
    val fullBody = (response.catalog ?: applyDelta(checkNotNull(response.delta), base, response.version)).toString()
    require(fullBody.toByteArray(Charsets.UTF_8).size <= MAX_COSMO_CATALOG_BYTES) {
        "Каталог превышает допустимый размер"
    }
    val catalog = parseRemoteClickerCatalog(fullBody)
    require(catalog.version == response.version)
    return ClickerCatalogUpdate(fullBody, catalog, response.sha256)
}

private fun applyDelta(delta: CardsDelta, base: ClickerCatalogSyncBase?, version: Int): JsonObject {
    require(base != null && delta.fromVersion == base.version && delta.fromSha256 == base.sha256 && version > base.version)
    val original = Json.parseToJsonElement(base.body) as? JsonObject ?: throw IllegalArgumentException("Некорректная база каталога")
    val originalCards = original["cards"] as? JsonArray ?: throw IllegalArgumentException("В базе отсутствуют карточки")
    val cards = originalCards.map {
        it as? JsonObject ?: throw IllegalArgumentException("Некорректная карточка в базе")
    }.associateByTo(linkedMapOf(), ::cardId)
    val removed = delta.deletedCardIds.toSet()
    val updated = delta.upsertCards.associateBy(::cardId)
    require(removed.size == delta.deletedCardIds.size && updated.size == delta.upsertCards.size)
    require(cards.keys.containsAll(removed) && removed.none { it in updated })
    cards.keys.removeAll(removed)
    cards.putAll(updated)

    val order = delta.cardOrder
    val orderedCards = if (order == null) cards.values.toList() else {
        require(order.size == cards.size && order.toSet() == cards.keys)
        order.map(cards::getValue)
    }
    return JsonObject(original + ("cards" to JsonArray(orderedCards)) + ("version" to JsonPrimitive(version)))
}

private fun cardId(card: JsonObject): String {
    val id = card["id"] as? JsonPrimitive
    require(id != null && id.isString && id.content.isNotEmpty())
    return id.content
}

internal fun parseRemoteClickerCatalog(body: String): ClickerCatalog = ClickerCatalog.parse(body).also { catalog ->
    require(catalog.version > 0 && catalog.rules.levels.isNotEmpty())
    val categories = catalog.categories.map { it.id }.toSet()
    require(categories.size == catalog.categories.size && catalog.categories.any { !it.hidden && !it.temporary })
    require(catalog.cardsById.size == catalog.cards.size)
    require(catalog.cards.all { card ->
        card.category in categories && card.requires.all { it.card in catalog.cardsById }
    })
}
