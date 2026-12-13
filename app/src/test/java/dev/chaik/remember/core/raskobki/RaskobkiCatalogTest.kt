package dev.chaik.remember.core.raskobki

import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaskobkiCatalogTest {
    @Test
    fun deltaKeepsDaysAndReplacesOrRemovesCardsByReleaseId() {
        val json = Json { ignoreUnknownKeys = true }
        val original = json.decodeFromString<RaskobkiCatalogUpdate>(
            """{"snapshot":4,"full":true,"days":[{"date":"2026-12-10","publicationStatus":"available",
                "card":{"releaseId":"2026-12-10-q1","type":"daily","contentRevision":1}}],
                "partners":[{"releaseId":"partner-a","type":"special"}],"removedReleaseIds":[]}""",
        ).applyTo(RaskobkiCatalog())
        val current = json.decodeFromString<RaskobkiCatalogUpdate>(
            """{"snapshot":5,"full":false,"days":[{"date":"2026-12-11","publicationStatus":"missing"}],
                "partners":[{"releaseId":"partner-b","type":"regular"}],"removedReleaseIds":["partner-a"]}""",
        ).applyTo(original)
        assertEquals(5L, current.snapshot)
        assertEquals(setOf("partner-b"), current.partners.keys)
        assertEquals(1L, current.days.getValue("2026-12-10").card?.contentRevision)
        assertEquals(setOf(LocalDate.parse("2026-12-11")), current.skippedDays)
        assertFalse(original.newDaily)
        assertFalse(original.newPartners)
        assertFalse(current.newDaily)
        assertTrue(current.newPartners)
        val completed = LocalDate.parse("2026-12-10")
        val state = RaskobkiState(c = true, completedAt = completed.atStartOfDay(RaskobkiZone).toInstant().toEpochMilli())
        assertEquals(listOf(completed), raskobkiStreak(mapOf(completed to state), completed.plusDays(2), current.skippedDays))
    }

    @Test
    fun latePublicationRaisesBadgeButAnEditionChangeDoesNot() {
        val date = "2026-12-14"
        val pending = RaskobkiCatalog(7, mapOf(date to RaskobkiCatalogDay(date, "pending")))
        val release = RaskobkiCatalogCard("$date-q1", "daily", contentRevision = 1)
        val published = RaskobkiCatalogDay(date, "available", release)
        val update = RaskobkiCatalogUpdate(8, false, listOf(published), emptyList(), emptyList())
        val arrived = update.applyTo(pending)
        assertTrue(arrived.newDaily)
        val edition = update.copy(snapshot = 9, days = listOf(published.copy(card = release.copy(contentRevision = 2))))
        assertFalse(edition.applyTo(arrived.copy(newDaily = false)).newDaily)
    }

    @Test
    fun incompatibleChildReopensParentWithoutRefundingHints() {
        val originalChild = RaskobkiNode("child", listOf(RaskobkiText("Clue")), listOf(sha256("old")), "o")
        val originalParent = RaskobkiNode("parent", listOf(originalChild), listOf(sha256("answer")), "a")
        val old = RaskobkiPuzzle(RaskobkiStart, "partner", "art", 1, 1, "", null, "", "", "", listOf(originalParent))
        val newChild = originalChild.copy(hashes = listOf(sha256("new")), firstLetter = "n")
        val fresh = old.copy(contentRevision = 2, root = listOf(originalParent.copy(parts = listOf(newChild))))
        val state = RaskobkiState(s = listOf("child", "parent"), h = listOf("child"), rv = listOf("parent"),
            x = mapOf("child" to "old", "parent" to "answer"), w = 3, e = 30)
        val updated = transferRaskobkiState(old, fresh, state)
        assertEquals(emptyList<String>(), updated.s)
        assertEquals(emptyList<String>(), updated.h)
        assertEquals(state.score, updated.score)
        assertEquals(30L, updated.e)
        assertFalse(updated.c)
    }
}
