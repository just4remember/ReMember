package dev.chaik.remember.feature.games.clicker

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ClickerCatalogSyncTest {
    private val baseHash = "a".repeat(64)
    private val targetHash = "b".repeat(64)
    private val original = catalog(4, card("first", extra = ""","description":"Старое описание","overlay":"old" """) + "," + card("deleted"))
    private val base = ClickerCatalogSyncBase(original, 4, baseHash)

    @Test
    fun appliesDeltaAcrossVersionsAndReplacesTheEntireCard() {
        val update = decodeClickerCatalogSync(delta(card("first", price = 3) + "," + card("new")), base)
        assertEquals(7, update.catalog.version)
        assertEquals(targetHash, update.sha256)
        assertEquals(listOf("first", "new"), update.catalog.cards.map { it.id })
        assertEquals(3.0, update.catalog.cards.first().baseCost, 0.0)
        assertEquals("", update.catalog.cards.first().description)
        assertNull(update.catalog.cards.first().overlay)
        assertEquals(Json.parseToJsonElement(original).jsonObject["extra"], Json.parseToJsonElement(update.body).jsonObject["extra"])
    }

    @Test
    fun followsExplicitCardOrder() {
        val response = delta(card("new"), extra = ""","cardOrder":["new","first"]""")
        val update = decodeClickerCatalogSync(response, base)
        assertEquals(listOf("new", "first"), update.catalog.cards.map { it.id })
    }

    @Test
    fun rejectsWrongBaseInvalidOrderAndBrokenDependency() {
        assertThrows(IllegalArgumentException::class.java) {
            decodeClickerCatalogSync(delta(card("new")), base.copy(sha256 = targetHash))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeClickerCatalogSync(delta(card("new"), extra = ""","cardOrder":["first","first"]"""), base)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val invalid = card("first", extra = ""","requires":[{"card":"deleted","level":1}]""")
            decodeClickerCatalogSync(delta(invalid), base)
        }
    }

    @Test
    fun acceptsFullSnapshotWhenTheBaseIsUnavailable() {
        val update = decodeClickerCatalogSync(
            """{"version":7,"sha256":"$targetHash","catalog":${catalog(7, card("new"))}}""",
            null,
        )
        assertEquals(7, update.catalog.version)
        assertEquals(listOf("new"), update.catalog.cards.map { it.id })
    }

    private fun delta(upserts: String, extra: String = "") = """
        {"version":7,"sha256":"$targetHash","delta":{
          "fromVersion":4,"fromSha256":"$baseHash","upsertCards":[$upserts],"deletedCardIds":["deleted"]$extra
        }}
    """.trimIndent()

    private fun catalog(version: Int, cards: String) = """
        {"version":$version,"rules":{"goal":100},"categories":[{"id":"planet","name":"Планета"}],
         "cards":[$cards],"extra":{"retained":true}}
    """.trimIndent()

    private fun card(id: String, price: Int = 1, extra: String = "") = """
        {"id":"$id","category":"planet","name":"$id","effect":"income","baseCost":$price,"costGrowth":1,"baseValue":1$extra}
    """.trimIndent()
}
