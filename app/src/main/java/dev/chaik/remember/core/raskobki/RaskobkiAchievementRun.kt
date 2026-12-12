package dev.chaik.remember.core.raskobki

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class RaskobkiReturnEvidence(
    val previousSessionId: String,
    val sessionId: String,
    val lastActiveAt: Long,
    val resumedAt: Long,
    val releaseId: String,
)

@Serializable
internal data class RaskobkiRunMarker(val session: String, val lastActiveAt: Long) {
    fun evidence(current: String, now: Long, releaseId: String): RaskobkiReturnEvidence? =
        if (session != current && now - lastActiveAt >= 2 * 60 * 60_000L) {
            RaskobkiReturnEvidence(session, current, lastActiveAt, now, releaseId)
        } else null
}

internal class RaskobkiAchievementRun(
    private val puzzle: RaskobkiPuzzle,
    initial: RaskobkiState,
    elapsedMs: Long,
) {
    val id: String = UUID.randomUUID().toString()
    var returnEvidence: RaskobkiReturnEvidence? = null
    var recorded = false
    private var combo = 0
    private var first = initial.s.isEmpty() && initial.w == 0 && initial.h.isEmpty() && initial.rv.isEmpty()
    private val readyAt = mutableMapOf<String, Long>()
    private val recent = ArrayDeque<Long>(4).apply { add(elapsedMs) }

    init {
        observeReady(initial, elapsedMs)
    }

    fun observeReady(state: RaskobkiState, elapsedMs: Long) {
        puzzle.ready(state.s).forEach { readyAt.putIfAbsent(it.id, elapsedMs) }
    }

    fun mistakeOrHint(elapsedMs: Long) {
        combo = 0
        first = false
        recent.clear()
        recent.add(elapsedMs)
    }

    fun solved(node: RaskobkiNode, state: RaskobkiState, elapsedMs: Long): Set<String> = buildSet {
        combo++
        add("open")
        if (first && combo == 1) add("first_try")
        if (first && combo == 3) add("first_three")
        if (combo >= 3) add("combo3")
        if (combo >= 5) add("combo5")
        fun solvedWithoutReveal(part: RaskobkiNode): Boolean =
            part.id in state.s && part.id !in state.rv && part.children.all(::solvedWithoutReveal)
        if (node.children.isNotEmpty() && solvedWithoutReveal(node)) add("chain")
        readyAt[node.id]?.let { since ->
            val wait = elapsedMs - since
            if (wait in 0..10_000) add("fast10")
            if (wait > 3_600_000) add("long_think")
        }
        recent.addLast(elapsedMs)
        if (recent.size > 4) recent.removeFirst()
        if (combo >= 3 && recent.size == 4 && elapsedMs - recent.first() < 60_000) add("fast_three")
        observeReady(state, elapsedMs)
    }
}

@Serializable
internal data class RaskobkiAchievementEvent(
    val releaseId: String? = null,
    val fact: String? = null,
    val activity: String? = null,
    val evidence: RaskobkiReturnEvidence? = null,
)

internal data class RaskobkiAchievementBatch(val releaseId: String?, val events: List<RaskobkiAchievementEvent>)

internal fun achievementBatches(
    queue: List<RaskobkiAchievementEvent>,
    progress: RaskobkiAchievementProgress,
    resultPending: (String) -> Boolean,
    completedRelease: String?,
): List<RaskobkiAchievementBatch> {
    val batches = queue.filter { it.releaseId == null || !resultPending(it.releaseId) }
        .groupBy { it.releaseId }.flatMap { (source, events) ->
            val dated = events.filter { it.activity != null }
            val evidence = events.lastOrNull { it.evidence != null }
            val facts = events.filter { it.fact != null && !progress.earned(it.fact) }.take(20)
            val first = facts + listOfNotNull(dated.firstOrNull(), evidence)
            listOf(RaskobkiAchievementBatch(source, first)) +
                dated.drop(1).map { RaskobkiAchievementBatch(source, listOf(it)) }
        }.take(24)
    return if (batches.isEmpty() || completedRelease != null && batches.none { it.releaseId == completedRelease }) {
        batches + RaskobkiAchievementBatch(completedRelease, emptyList())
    } else batches
}
