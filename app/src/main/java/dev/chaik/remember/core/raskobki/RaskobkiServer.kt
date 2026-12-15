package dev.chaik.remember.core.raskobki

import dev.chaik.remember.BuildConfig
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal enum class RaskobkiMode {
    @SerialName("native") NATIVE,
    @SerialName("website") WEBSITE,
}

@Serializable
internal data class RaskobkiConfig(
    val schemaVersion: Int,
    val revision: Long,
    val mode: RaskobkiMode,
    val progressPathTemplate: String,
    val syncIntervalSeconds: Int = 60,
) {
    fun progressRoute(): RaskobkiProgressRoute? =
        if (schemaVersion == 1 && revision > 0) RaskobkiProgressRoute.parse(progressPathTemplate) else null

    companion object {
        val BuiltIn = RaskobkiConfig(1, 1, RaskobkiMode.NATIVE, BuildConfig.RASKOBKI_PROGRESS_PATH_TEMPLATE)
    }
}

@ConsistentCopyVisibility
internal data class RaskobkiProgressRoute private constructor(val accounts: String, val results: String) {
    fun parent(uid: String): String? =
        uid.takeIf { it.isNotBlank() && it.none { char -> char in "/%?#\\" || char.isISOControl() } && it != "." && it != ".." }
            ?.let { "$accounts/$it" }

    fun document(uid: String, day: LocalDate, releaseId: String): String? =
        parent(uid)?.takeIf { releaseId == "$day-q1" }?.let { "$it/$results/$releaseId" }

    fun releaseDocument(uid: String, releaseId: String): String? =
        parent(uid)?.takeIf { RaskobkiReleaseId.matches(releaseId) }?.let { "$it/$results/$releaseId" }

    companion object {
        private val CollectionId = Regex("[A-Za-z0-9_][A-Za-z0-9_-]{0,127}")

        fun parse(template: String): RaskobkiProgressRoute? {
            val segments = template.split('/')
            if (segments.size != 4 || segments[1] != "{uid}" || segments[3] != "{releaseId}") return null
            fun allowed(id: String) = CollectionId.matches(id) && !(id.startsWith("__") && id.endsWith("__"))
            return if (allowed(segments[0]) && allowed(segments[2])) RaskobkiProgressRoute(segments[0], segments[2]) else null
        }
    }
}

@Serializable
data class RaskobkiPartnership(
    val partnerName: String = "",
    val eventName: String = "",
    val logoUrl: String? = null,
    val inGameOnly: Boolean = false,
)

@Serializable
internal data class RaskobkiPresentation(val cardText: String, val partnership: RaskobkiPartnership?) {
    fun applyTo(puzzle: RaskobkiPuzzle) = puzzle.copy(cardText = cardText, partnership = partnership)
}

@Serializable
internal data class RaskobkiServerRelease(
    val schemaVersion: Int,
    val answerModel: String,
    val date: String,
    val releaseId: String,
    val artifactId: String,
    val contentRevision: Long,
    val scoringVersion: Long,
    val era: String,
    val region: String,
    val cardText: String,
    val cardImage: String? = null,
    val fact: String,
    val sourceUrl: String? = null,
    val root: List<Part>,
    val fragments: Map<String, Fragment>,
    val partnership: RaskobkiPartnership? = null,
) {
    @Serializable
    data class Part(val text: String? = null, val fragmentId: String? = null)

    @Serializable
    data class Fragment(
        val parts: List<Part>,
        val acceptedHashes: List<String>,
        val firstLetter: String,
        val canonicalFormat: Format? = null,
    )

    @Serializable
    data class Format(
        val characterCount: Int,
        val uppercase: Set<Int>,
        val yo: Set<Int>,
        val separators: List<Separator>,
    )

    @Serializable
    data class Separator(val after: Int, val value: String)

    fun toPuzzle(day: LocalDate, expectedId: String = "$day-q1"): RaskobkiPuzzle? = runCatching {
        require(schemaVersion == 1 && answerModel == "raskobki-v2" && date == day.toString() &&
            releaseId == expectedId && RaskobkiReleaseId.matches(releaseId))
        require(artifactId.isNotBlank() && contentRevision > 0 && scoringVersion > 0)
        val seen = mutableSetOf<String>()
        fun parts(items: List<Part>, depth: Int): List<RaskobkiPart> {
            require(depth <= 64)
            return items.map { part ->
                val id = part.fragmentId
                if (id == null) {
                    RaskobkiText(requireNotNull(part.text))
                } else {
                    require(part.text == null && id.isNotBlank() && seen.add(id))
                    val node = fragments.getValue(id)
                    require(node.acceptedHashes.isNotEmpty() && node.acceptedHashes.all(Hash::matches))
                    val format = node.canonicalFormat?.let {
                        RaskobkiAnswerFormat(it.characterCount, it.uppercase, it.yo, it.separators.associate { pair -> pair.after to pair.value })
                    }
                    RaskobkiNode(id, parts(node.parts, depth + 1), node.acceptedHashes, node.firstLetter, format)
                }
            }
        }
        val tree = parts(root, 0)
        require(tree.any { it is RaskobkiNode } && seen.size == fragments.size)
        RaskobkiPuzzle(
            day = day,
            puzzleId = releaseId,
            artifactId = artifactId,
            contentRevision = contentRevision,
            scoringVersion = scoringVersion,
            fact = fact,
            sourceUrl = sourceUrl?.takeIf { it.startsWith("https://") },
            era = era,
            region = region,
            cardText = cardText,
            root = tree,
            cardImage = cardImage?.takeIf { it.startsWith(BuildConfig.RASKOBKI_ART_PREFIX) },
            schemaVersion = PUBLIC_RELEASE_SCHEMA,
            partnership = partnership,
        )
    }.getOrNull()

    companion object {
        private val Hash = Regex("[0-9a-f]{64}")
    }
}
