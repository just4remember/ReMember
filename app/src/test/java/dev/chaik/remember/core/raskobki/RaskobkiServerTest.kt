package dev.chaik.remember.core.raskobki

import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RaskobkiServerTest {
    private val day = LocalDate.parse("2026-09-01")
    private val json = Json { ignoreUnknownKeys = true }
    private val release = """
        {
          "schemaVersion": 1, "answerModel": "raskobki-v2", "date": "$day", "releaseId": "$day-q1",
          "artifactId": "artifact", "contentRevision": 3, "scoringVersion": 1,
          "era": "", "region": "", "cardText": "Карточка", "fact": "Факт",
          "root": [{"text": "Текст "}, {"fragmentId": "outer"}],
          "fragments": {
            "outer": {
              "parts": [{"fragmentId": "inner"}], "acceptedHashes": ["${sha256("слово")}"], "firstLetter": "с"
            },
            "inner": {
              "parts": [{"text": "Подсказка"}], "acceptedHashes": ["${sha256("еж")}"], "firstLetter": "Ё",
              "canonicalFormat": {"characterCount": 2, "uppercase": [0], "yo": [0], "separators": []}
            }
          }
        }
    """.trimIndent()

    @Test
    fun serverReleaseRetainsFragmentIdsAndMatchesAnswersOffline() {
        val puzzle = checkNotNull(json.decodeFromString<RaskobkiServerRelease>(release).toPuzzle(day))
        val inner = checkNotNull(puzzle.match(" ЁЖ ", emptySet()))
        assertEquals("inner", inner.id)
        assertEquals("Ёж", puzzle.displayAnswer(inner, " ЁЖ "))
        assertNull(puzzle.match("слово", emptySet()))
        assertEquals("outer", puzzle.match("слово", setOf(inner.id))?.id)
        assertEquals(3L, puzzle.contentRevision)
    }

    @Test
    fun cachedReleaseCanReceivePartnerPresentationWithoutChangingGameplay() {
        val cached = checkNotNull(json.decodeFromString<RaskobkiServerRelease>(release).toPuzzle(day))
        assertNull(cached.partnership)
        val updatedRelease = release.replace(
            "\"cardText\": \"Карточка\"",
            """
                "cardText": "Описание выпуска",
                "partnership": {
                    "partnerName": "N + 1", "eventName": "Нобелевская специальная",
                    "logoUrl": "https://example.test/partner.png", "inGameOnly": true
                }
            """.trimIndent(),
        )
        val fresh = checkNotNull(json.decodeFromString<RaskobkiServerRelease>(updatedRelease).toPuzzle(day))
        val partner = RaskobkiPartnership("N + 1", "Нобелевская специальная", "https://example.test/partner.png", true)
        assertEquals(partner, fresh.partnership)
        val presentation = RaskobkiPresentation(fresh.cardText, fresh.partnership)
        val stored = json.encodeToString(RaskobkiPresentation.serializer(), presentation)
        val migrated = json.decodeFromString<RaskobkiPresentation>(stored).applyTo(cached)
        assertEquals(cached.copy(cardText = "Описание выпуска", partnership = partner), migrated)
        assertEquals("outer", migrated.match("слово", setOf("inner"))?.id)
    }

    @Test
    fun rejectsBrokenOrUnsupportedRelease() {
        val data = json.decodeFromString<RaskobkiServerRelease>(release)
        assertNull(data.toPuzzle(day.plusDays(1)))
        assertNull(data.copy(answerModel = "unknown").toPuzzle(day))
        assertNull(data.copy(fragments = data.fragments - "inner").toPuzzle(day))
        val cycle = data.fragments + ("inner" to data.fragments.getValue("inner").copy(parts = data.root))
        assertNull(data.copy(fragments = cycle).toPuzzle(day))
    }

    @Test
    fun remoteConfigRequiresValidVersionAndRelativeFirestorePath() {
        val config = json.decodeFromString<RaskobkiConfig>(
            """{"schemaVersion":1,"revision":7,"mode":"website","progressPathTemplate":"players/{uid}/archive/{releaseId}"}""",
        )
        assertEquals(RaskobkiMode.WEBSITE, config.mode)
        val route = checkNotNull(config.progressRoute())
        assertEquals("players/player_1", route.parent("player_1"))
        assertEquals("archive", route.results)
        assertEquals("players/player_1/archive/$day-q1", route.document("player_1", day, "$day-q1"))
        assertNull(route.document("player_1", day, "${day.plusDays(1)}-q1"))
        assertNull(route.parent("other%2Fuid"))
        assertNull(config.copy(schemaVersion = 2).progressRoute())
        assertNull(config.copy(progressPathTemplate = "https://example.test/{uid}/{releaseId}").progressRoute())
        assertNull(config.copy(progressPathTemplate = "players/{uid}/__private__/{releaseId}").progressRoute())
        assertNotNull(RaskobkiConfig.BuiltIn.progressRoute())
        assertFalse(RaskobkiConfig.BuiltIn.mode == RaskobkiMode.WEBSITE)
    }
}
