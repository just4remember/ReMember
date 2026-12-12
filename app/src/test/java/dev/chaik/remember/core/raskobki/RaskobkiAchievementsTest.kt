package dev.chaik.remember.core.raskobki

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaskobkiAchievementsTest {
    @Test
    fun keepsOfflineEventsUntilTheirReleaseResultHasSynced() {
        val source = "2026-12-10-q1"
        val fact = RaskobkiAchievementEvent(source, fact = "first_try")
        val tutorial = RaskobkiAchievementEvent(fact = "tutorial")
        val firstDay = RaskobkiAchievementEvent(source, activity = "2026-12-10")
        val secondDay = RaskobkiAchievementEvent(source, activity = "2026-12-11")
        val queue = listOf(fact, tutorial, firstDay, secondDay)
        val saved = Json.decodeFromString<List<RaskobkiAchievementEvent>>(Json.encodeToString(queue))
        val pending = achievementBatches(saved, RaskobkiAchievementProgress(), { it == source }, null)
        assertEquals(listOf(RaskobkiAchievementBatch(null, listOf(tutorial))), pending)
        val acknowledged = achievementBatches(saved, RaskobkiAchievementProgress(), { false }, null)
        assertEquals(listOf(fact, firstDay), acknowledged[0].events)
        assertEquals(listOf(secondDay), acknowledged[1].events)
        assertEquals(listOf(tutorial), acknowledged[2].events)
    }

    @Test
    fun recordsStreaksAndTimingAndResetsComboAfterHint() {
        val nodes = (1..5).map { RaskobkiNode(it.toString(), emptyList(), emptyList(), "") }
        val puzzle = RaskobkiPuzzle(
            day = LocalDate.parse("2026-12-10"), puzzleId = "2026-12-10-q1", artifactId = "artifact",
            contentRevision = 1, scoringVersion = 1, fact = "", sourceUrl = null, era = "", region = "",
            cardText = "", root = nodes,
        )
        val run = RaskobkiAchievementRun(puzzle, RaskobkiState(), 0)
        val first = run.solved(nodes[0], RaskobkiState(s = listOf("1")), 2_000)
        assertTrue("first_try" in first && "fast10" in first)
        run.solved(nodes[1], RaskobkiState(s = listOf("1", "2")), 4_000)
        val third = run.solved(nodes[2], RaskobkiState(s = listOf("1", "2", "3")), 6_000)
        assertTrue(third.containsAll(listOf("combo3", "first_three", "fast_three")))
        run.mistakeOrHint(7_000)
        assertFalse("combo3" in run.solved(nodes[3], RaskobkiState(s = listOf("1", "2", "3", "4")), 9_000))
        assertNull(RaskobkiRunMarker("old", 100).evidence("new", 1_000, puzzle.puzzleId))
        assertEquals("old", RaskobkiRunMarker("old", 100).evidence("new", 7_200_100, puzzle.puzzleId)?.previousSessionId)
    }
    @Test
    fun queuedSeenMarkSurvivesCacheRoundTripAndAffectsOnlyEarnedAwards() {
        val progress = RaskobkiAchievementProgress(
            awarded = mapOf("tutorial" to JsonPrimitive("2026-12-10T12:00:00Z"), "open" to JsonPrimitive(1796904000000)),
            pendingSeen = setOf("tutorial"),
        )
        val raw = Json.encodeToString(RaskobkiAchievementProgress.serializer(), progress)
        val restored = Json.decodeFromString<RaskobkiAchievementProgress>(raw)
        assertTrue(restored.earned("tutorial"))
        assertFalse(restored.isNew("tutorial"))
        assertTrue(restored.isNew("open"))
        assertFalse(restored.isNew("locked"))
    }
}
