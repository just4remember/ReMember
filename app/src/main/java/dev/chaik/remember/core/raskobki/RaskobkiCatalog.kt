package dev.chaik.remember.core.raskobki

import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.Serializable

internal val RaskobkiReleaseId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")

internal const val RaskobkiManualSyncIntervalMillis = 5_000L

internal enum class RaskobkiCatalogSyncResult { Updated, Unchanged, Failed }

internal data class RaskobkiDebugBadges(val newDaily: Boolean = false, val newPartners: Boolean = false)

@Serializable
internal data class RaskobkiCatalog(
    val snapshot: Long? = null,
    val days: Map<String, RaskobkiCatalogDay> = emptyMap(),
    val partners: Map<String, RaskobkiCatalogCard> = emptyMap(),
    val newDaily: Boolean = false,
    val newPartners: Boolean = false,
) {
    val skippedDays: Set<LocalDate>
        get() = days.values.filter { it.publicationStatus in setOf("missing", "skipped") }
            .mapTo(mutableSetOf()) { LocalDate.parse(it.date) }
}

internal fun transferRaskobkiState(old: RaskobkiPuzzle?, fresh: RaskobkiPuzzle, state: RaskobkiState): RaskobkiState {
    val previous = old?.nodes().orEmpty().associateBy { it.id }
    val accepted = linkedSetOf<String>()
    val newNodes = fresh.nodes()
    for (node in newNodes.asReversed()) {
        if (node.id !in state.s || node.children.any { it.id !in accepted }) continue
        val answer = state.x[node.id]
        val earlier = previous[node.id]
        if (answer != null) {
            if (sha256(normalizeAnswer(answer, fresh.schemaVersion)) in node.hashes) accepted += node.id
        } else if (earlier != null && old?.schemaVersion == fresh.schemaVersion && earlier.hashes == node.hashes &&
            earlier.children.map { it.id } == node.children.map { it.id } && earlier.canonicalFormat == node.canonicalFormat) {
            accepted += node.id
        }
    }
    val shownLetters = newNodes.filter { previous[it.id]?.firstLetter == it.firstLetter && it.id in state.h }.map { it.id }
    return state.copy(s = accepted.toList(), x = state.x.filterKeys { it in accepted },
        h = shownLetters, rv = state.rv.filter { it in accepted },
        paidHints = (state.paidHints + state.h).distinct(), paidReveals = (state.paidReveals + state.rv).distinct())
}

@Serializable
internal data class RaskobkiCatalogDay(
    val date: String,
    val publicationStatus: String,
    val card: RaskobkiCatalogCard? = null,
)

@Serializable
internal data class RaskobkiCatalogCard(
    val releaseId: String,
    val type: String,
    val title: String = "",
    val date: String? = null,
    val partner: String? = null,
    val coverUrl: String? = null,
    val availableFrom: String? = null,
    val availableUntil: String? = null,
    val archiveAfterExpiry: Boolean = false,
    val contentRevision: Long = 0,
) {
    val startDay: LocalDate?
        get() = availableFrom?.let { runCatching { Instant.parse(it).atZone(RaskobkiZone).toLocalDate() }.getOrNull() }
            ?: date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val endDay: LocalDate?
        get() = availableUntil?.let { runCatching { Instant.parse(it).atZone(RaskobkiZone).toLocalDate() }.getOrNull() }
}

@Serializable
internal data class RaskobkiCatalogUpdate(
    val snapshot: Long,
    val full: Boolean,
    val days: List<RaskobkiCatalogDay>,
    val partners: List<RaskobkiCatalogCard>,
    val removedReleaseIds: List<String>,
    val config: RaskobkiConfig? = null,
) {
    fun applyTo(previous: RaskobkiCatalog): RaskobkiCatalog {
        require(snapshot >= 0 && (full || (previous.snapshot?.let { snapshot >= it } == true)))
        require(days.all { LocalDate.parse(it.date) >= RaskobkiStart &&
            it.publicationStatus in setOf("available", "pending", "missing", "upstream_unavailable", "skipped") &&
            (it.card?.releaseId == "${it.date}-q1" || it.card == null && it.publicationStatus != "available") })
        require(partners.all { RaskobkiReleaseId.matches(it.releaseId) && it.type in setOf("regular", "special") })
        val base = if (full) RaskobkiCatalog() else previous
        val detectNew = previous.snapshot != null
        return RaskobkiCatalog(
            snapshot = snapshot,
            days = base.days + days.associateBy { it.date },
            partners = (base.partners - removedReleaseIds.toSet()) + partners.associateBy { it.releaseId },
            newDaily = previous.newDaily || detectNew && days.any { day ->
                day.publicationStatus == "available" && previous.days[day.date]?.publicationStatus != "available"
            },
            newPartners = previous.newPartners || detectNew && partners.any { it.releaseId !in previous.partners },
        )
    }
}

@Serializable
internal data class RaskobkiSecret(val card: RaskobkiCatalogCard, val url: String, val addedAt: Long)

@Serializable
internal data class RaskobkiSecretResponse(val url: String, val releaseId: String, val release: RaskobkiServerRelease)

internal sealed interface RaskobkiSecretImport {
    data class Added(val releaseId: String) : RaskobkiSecretImport
    data object SignIn : RaskobkiSecretImport
    data object Invalid : RaskobkiSecretImport
    data object Unavailable : RaskobkiSecretImport
    data object Failed : RaskobkiSecretImport
}
