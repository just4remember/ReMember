package dev.chaik.remember.core.raskobki

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import dev.chaik.remember.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val AchievementImagePath =
    Regex(Regex.escape(BuildConfig.RASKOBKI_ACHIEVEMENTS_IMAGE_PREFIX) + "(thumbs/)?[A-Za-z0-9_-]+\\.(png|webp|jpg|jpeg)")

@Serializable
internal data class RaskobkiAchievement(
    val id: String,
    val title: String,
    val description: String,
    val category: String,
    val image: String,
    val thumbnail: String? = null,
    val hidden: Boolean = false,
    val available: Boolean = true,
) {
    fun imageUrl(path: String = image): String? =
        path.takeIf { AchievementImagePath.matches(it) }?.let { BuildConfig.RASKOBKI_SITE_URL.trimEnd('/') + it }
}

@Serializable
internal data class RaskobkiAchievementProgress(
    val awarded: Map<String, JsonPrimitive> = emptyMap(),
    val seen: Set<String> = emptySet(),
    val pendingSeen: Set<String> = emptySet(),
    val earnedIn: Map<String, String> = emptyMap(),
) {
    fun earned(id: String): Boolean = awarded[id]?.let { it != JsonNull && it.content != "false" } == true
    fun isNew(id: String): Boolean = earned(id) && id !in seen && id !in pendingSeen
}

internal data class RaskobkiAchievementCollection(
    val uid: String? = null,
    val catalog: List<RaskobkiAchievement> = emptyList(),
    val progress: RaskobkiAchievementProgress? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

internal class RaskobkiAchievements(
    private val prefs: SharedPreferences,
    private val active: (RaskobkiRepository.Session) -> Boolean,
    private val token: suspend (RaskobkiRepository.Session) -> String?,
    private val resultPending: (uid: String, releaseId: String) -> Boolean,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val mutableCollection = MutableStateFlow(RaskobkiAchievementCollection())
    val collection = mutableCollection.asStateFlow()
    private val notifications = Channel<Pair<RaskobkiRepository.Session, RaskobkiAchievement>>(Channel.BUFFERED)
    val awards = notifications.receiveAsFlow()
    private var lastRefresh: Pair<RaskobkiRepository.Session, Long>? = null
    private val queueLock = Any()

    fun enqueue(session: RaskobkiRepository.Session, events: List<RaskobkiAchievementEvent>): Boolean {
        val uid = session.uid ?: return false
        if (!active(session) || events.isEmpty()) return false
        return synchronized(queueLock) {
            val pending = readQueue(uid)
            val progress = readProgress(uid)
            val sentDays = prefs.getStringSet("achievement_days_$uid", emptySet()).orEmpty()
            val valid = events.filterNot {
                it.fact != null && progress?.earned(it.fact) == true || it.activity?.let(sentDays::contains) == true
            }
            val next = (pending + valid).distinct()
            if (next == pending) false else {
                writeQueue(uid, next)
                true
            }
        }
    }

    fun hasPending(session: RaskobkiRepository.Session): Boolean {
        val uid = session.uid ?: return false
        return readQueue(uid).any { it.releaseId == null || !resultPending(uid, it.releaseId) } ||
            readProgress(uid)?.pendingSeen?.isNotEmpty() == true
    }

    fun recordActivity(session: RaskobkiRepository.Session, releaseId: String, run: RaskobkiAchievementRun, hadProgress: Boolean) {
        val uid = session.uid ?: return
        if (!active(session)) return
        val key = "achievement_run_$uid/$releaseId"
        val now = System.currentTimeMillis()
        if (!run.recorded && hadProgress) {
            run.returnEvidence = prefs.getString(key, null)?.let {
                runCatching { json.decodeFromString<RaskobkiRunMarker>(it) }.getOrNull()
            }?.evidence(run.id, now, releaseId)
        }
        run.recorded = true
        prefs.edit { putString(key, json.encodeToString(RaskobkiRunMarker(run.id, now))) }
    }

    fun stayActive(session: RaskobkiRepository.Session, releaseId: String, run: RaskobkiAchievementRun) {
        if (run.recorded) recordActivity(session, releaseId, run, hadProgress = false)
    }

    suspend fun refresh(session: RaskobkiRepository.Session, force: Boolean = false, releaseId: String? = null) =
        withContext(Dispatchers.IO) {
            val uid = session.uid ?: return@withContext
            lock.withLock {
                if (!active(session)) return@withLock
                val refresh = lastRefresh
                if (!force && refresh?.first == session && SystemClock.elapsedRealtime() - refresh.second < 15_000) {
                    return@withLock
                }
                val previous = readProgress(uid)
                val cachedCatalog = readCatalog()
                mutableCollection.value = RaskobkiAchievementCollection(uid, cachedCatalog, previous, loading = true)
                try {
                    val catalog = if (cachedCatalog.isEmpty() ||
                        System.currentTimeMillis() - prefs.getLong(CATALOG_AT, 0) >= CATALOG_TTL
                    ) {
                        try {
                            val raw = RaskobkiApi.download(CATALOG_URL, 256 * 1024).decodeToString()
                            json.decodeFromString<List<RaskobkiAchievement>>(raw).also {
                                check(it.isNotEmpty())
                                prefs.edit {
                                    putString(CATALOG, raw)
                                    putLong(CATALOG_AT, System.currentTimeMillis())
                                }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (cachedCatalog.isEmpty()) throw error
                            cachedCatalog
                        }
                    } else cachedCatalog
                    val bearer = token(session) ?: error("No active Firebase session")
                    if (!active(session)) return@withLock
                    var progress = previous ?: RaskobkiAchievementProgress()
                    val batches = achievementBatches(readQueue(uid), progress, { resultPending(uid, it) }, releaseId)
                    for ((source, batch) in batches) {
                        if (!active(session)) return@withLock
                        val facts = batch.mapNotNull { it.fact }.distinct()
                        val evidence = batch.lastOrNull { it.evidence != null }?.evidence
                        var more: Boolean
                        var pages = 0
                        do {
                            val response = call(uid, bearer, "sync") {
                                put("facts", JsonArray(facts.map(::JsonPrimitive)))
                                put("activity", batch.firstNotNullOfOrNull { it.activity }?.let(::JsonPrimitive) ?: JsonNull)
                                put("factSources", buildJsonObject { if (source != null) facts.forEach { put(it, source) } })
                                put("gameReleaseId", source?.let(::JsonPrimitive) ?: JsonNull)
                                put("returnEvidence", evidence?.let {
                                    json.encodeToJsonElement(RaskobkiReturnEvidence.serializer(), it)
                                } ?: JsonNull)
                            }
                            if (!active(session)) return@withLock
                            val old = progress
                            progress = saveResponse(uid, response, old)
                            if (previous != null || facts.isNotEmpty() || releaseId != null) {
                                catalog.filter { progress.isNew(it.id) && !old.earned(it.id) }.forEach {
                                    notifications.trySend(session to it)
                                }
                            }
                            more = response["more"] == JsonPrimitive(true)
                            pages++
                        } while (more && pages < 10)
                        synchronized(queueLock) {
                            val queued = readQueue(uid)
                            val remaining = queued.filterNot {
                                it.fact?.let(progress::earned) == true ||
                                    it.evidence != null && progress.earned("return_finish") ||
                                    it in batch && it.activity != null && !more
                            }
                            if (remaining != queued) writeQueue(uid, remaining)
                            if (!more) batch.firstNotNullOfOrNull { it.activity }?.let { day ->
                                val key = "achievement_days_$uid"
                                val sent = prefs.getStringSet(key, emptySet()).orEmpty() + day
                                prefs.edit { putStringSet(key, sent.sorted().takeLast(128).toSet()) }
                            }
                        }
                    }
                    mutableCollection.value = RaskobkiAchievementCollection(uid, catalog, progress)
                    sendSeen(session, uid, bearer, progress)
                    lastRefresh = session to SystemClock.elapsedRealtime()
                    if (BuildConfig.DEBUG) Log.d(TAG, "Achievements synchronized")
                } catch (error: CancellationException) {
                    if (active(session)) mutableCollection.value = mutableCollection.value.copy(loading = false)
                    throw error
                } catch (error: Exception) {
                    if (active(session)) {
                        Log.w(TAG, "Achievement refresh failed: ${(error as? RaskobkiApiException)?.status ?: error.javaClass.simpleName}")
                        mutableCollection.value = mutableCollection.value.copy(
                            catalog = readCatalog(), progress = readProgress(uid), loading = false, failed = true,
                        )
                    }
                }
            }
        }

    suspend fun markSeen(session: RaskobkiRepository.Session, id: String) = withContext(Dispatchers.IO) {
        val uid = session.uid ?: return@withContext
        lock.withLock {
            if (!active(session)) return@withLock
            val progress = readProgress(uid) ?: return@withLock
            if (!progress.isNew(id)) return@withLock
            val queued = progress.copy(pendingSeen = progress.pendingSeen + id)
            saveProgress(uid, queued)
            if (mutableCollection.value.uid == uid) mutableCollection.value = mutableCollection.value.copy(progress = queued)
            try {
                token(session)?.let { sendSeen(session, uid, it, queued) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Отметка уже сохранена и отправится при следующем обновлении коллекции.
            }
        }
    }

    private fun sendSeen(
        session: RaskobkiRepository.Session, uid: String, bearer: String, progress: RaskobkiAchievementProgress,
    ) {
        if (progress.pendingSeen.isEmpty() || !active(session)) return
        val response = call(uid, bearer, "seen") {
            put("seen", JsonArray(progress.pendingSeen.map(::JsonPrimitive)))
        }
        if (!active(session)) return
        val updated = saveResponse(uid, response, progress)
        if (mutableCollection.value.uid == uid) mutableCollection.value = mutableCollection.value.copy(progress = updated)
    }

    private fun call(
        uid: String, bearer: String, action: String,
        fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ) = RaskobkiApi.call(BuildConfig.RASKOBKI_ACHIEVEMENTS_FUNCTION, buildJsonObject {
        put("action", action)
        put("expectedUid", uid)
        fields()
    }, bearer)

    private fun saveResponse(
        uid: String, response: JsonObject, previous: RaskobkiAchievementProgress,
    ): RaskobkiAchievementProgress {
        val awarded = checkNotNull(response["awarded"] as? JsonObject).mapNotNull { (id, value) ->
            (value as? JsonPrimitive)?.let { id to it }
        }.toMap()
        val seen = (response["seen"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        val earnedIn = (response["earnedIn"] as? JsonObject).orEmpty().mapNotNull { (id, value) ->
            (value as? JsonPrimitive)?.takeIf { it.isString }?.let { id to it.content }
        }.toMap()
        return RaskobkiAchievementProgress(awarded, previous.seen + seen, previous.pendingSeen - seen, previous.earnedIn + earnedIn)
            .also { saveProgress(uid, it) }
    }

    private fun readCatalog(): List<RaskobkiAchievement> = prefs.getString(CATALOG, null)?.let {
        runCatching { json.decodeFromString<List<RaskobkiAchievement>>(it) }.getOrNull()
    }.orEmpty()

    private fun readProgress(uid: String): RaskobkiAchievementProgress? = prefs.getString("achievements_$uid", null)?.let {
        runCatching { json.decodeFromString<RaskobkiAchievementProgress>(it) }.getOrNull()
    }

    private fun saveProgress(uid: String, progress: RaskobkiAchievementProgress) = prefs.edit {
        putString("achievements_$uid", json.encodeToString(RaskobkiAchievementProgress.serializer(), progress))
    }

    private fun readQueue(uid: String): List<RaskobkiAchievementEvent> = prefs.getString("achievement_queue_$uid", null)?.let {
        runCatching { json.decodeFromString<List<RaskobkiAchievementEvent>>(it) }.getOrNull()
    }.orEmpty()

    private fun writeQueue(uid: String, queue: List<RaskobkiAchievementEvent>) = prefs.edit {
        putString("achievement_queue_$uid", json.encodeToString(queue))
    }

    private companion object {
        const val TAG = "Raskobki"
        const val CATALOG = "achievement_catalog"
        const val CATALOG_AT = "achievement_catalog_at"
        const val CATALOG_TTL = 24 * 60 * 60_000L
        val CATALOG_URL = BuildConfig.RASKOBKI_SITE_URL.trimEnd('/') + BuildConfig.RASKOBKI_ACHIEVEMENTS_CATALOG_PATH
    }
}
