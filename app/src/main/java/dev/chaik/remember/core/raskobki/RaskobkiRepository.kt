package dev.chaik.remember.core.raskobki

import android.content.Context
import android.os.SystemClock
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.core.network.NetworkMonitor
import dev.chaik.remember.core.network.NetworkType
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import java.time.Instant
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Как загрузился выпуск. */
sealed interface RaskobkiLoad {
    data class Ready(val puzzle: RaskobkiPuzzle) : RaskobkiLoad

    /** Выпуск закрыт или в незнакомом виде: его показывает только сайт. */
    data object OnlyOnSite : RaskobkiLoad

    /** Администратор включил переход на сайт для всех выпусков. */
    data object WebsiteMode : RaskobkiLoad

    /** Нет интернета или сервер не ответил. */
    data object Failed : RaskobkiLoad
}

data class RaskobkiAccount(
    val uid: String,
    val email: String,
    val name: String?,
    val avatar: RaskobkiAvatarSettings? = null,
)

/**
 * Ра[скобки]: выпуски, прогресс на телефоне и аккаунт сайта. Выпуск хранится
 * в кеше, данные аккаунта читаются не чаще раза в 5 минут — каждое чтение стоит автору игры денег.
 */
class RaskobkiRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Картинки выпусков: скачиваются один раз и дальше видны без сети. */
    private val artDir = java.io.File(context.filesDir, "raskobki-art")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkMonitor = NetworkMonitor(context.applicationContext)

    private var local = readProgress()
    private var results = parseSavedStates(prefs.all, RESULT_PREFIX)
    private val _progress = MutableStateFlow(mergeWithResults(results, local))
    private val _account = MutableStateFlow(readAccount())
    private val _releaseProgress = MutableStateFlow(readReleaseProgress(_account.value?.uid))
    internal val releaseProgress: StateFlow<Map<String, RaskobkiState>> = _releaseProgress
    private val _secrets = MutableStateFlow(readSecrets(_account.value?.uid))
    internal val secrets: StateFlow<List<RaskobkiSecret>> = _secrets
    private val _catalog = MutableStateFlow(readSaved<RaskobkiCatalog>(CATALOG_KEY) ?: RaskobkiCatalog())
    internal val catalog: StateFlow<RaskobkiCatalog> = _catalog
    private val _debugNewReleases = MutableStateFlow(RaskobkiDebugBadges())
    internal val debugNewReleases: StateFlow<RaskobkiDebugBadges> = _debugNewReleases
    private val _catalogFailed = MutableStateFlow(false)
    internal val catalogFailed: StateFlow<Boolean> = _catalogFailed
    private val releaseLock = Mutex()
    private var nextCatalogCheck = 0L
    private var lastCatalogRequest = 0L
    private var nextManualCatalogCheck = 0L
    private val _ready = MutableStateFlow(_account.value == null || prefs.getBoolean(KEY_RESULTS_SAVED, false))

    /** Прогресс по дням вместе с результатами аккаунта. */
    val progress: StateFlow<Map<LocalDate, RaskobkiState>> = _progress
    val account: StateFlow<RaskobkiAccount?> = _account

    private val _pendingReleases = MutableStateFlow(_account.value?.uid?.let(::pendingReleaseIds).orEmpty())
    val pendingReleases: StateFlow<Set<String>> = _pendingReleases

    private val configLock = Mutex()
    private val _config = MutableStateFlow(
        prefs.getString(KEY_CONFIG, null)?.let(::parseConfig) ?: RaskobkiConfig.BuiltIn,
    )
    internal val config: StateFlow<RaskobkiConfig> = _config
    private var nextConfigCheck = 0L

    /** false — аккаунт есть, но его результатов ещё нет: решённый выпуск выглядел бы нерешённым. */
    val ready: StateFlow<Boolean> = _ready

    private val _bracketColor = MutableStateFlow(readColor(KEY_BRACKET_COLOR))
    private val _answerColor = MutableStateFlow(readColor(KEY_ANSWER_COLOR))

    /** Цвет скобок ARGB, null — как акцент темы. */
    val bracketColor: StateFlow<Long?> = _bracketColor

    /** Цвет верных ответов ARGB, null — как в теме. */
    val answerColor: StateFlow<Long?> = _answerColor

    fun setBracketColor(color: Long?) {
        _bracketColor.value = color
        writeColor(KEY_BRACKET_COLOR, color)
    }

    fun setAnswerColor(color: Long?) {
        _answerColor.value = color
        writeColor(KEY_ANSWER_COLOR, color)
    }

    private fun readColor(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0) else null

    private fun writeColor(key: String, color: Long?) = prefs.edit {
        if (color == null) remove(key) else putLong(key, color)
    }

    /** Письмо ушло на этот адрес, ждём ссылку. Переживает уход в почту и перезапуск. */
    var pendingEmail: String?
        get() = prefs.getString(KEY_PENDING, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_PENDING) else putString(KEY_PENDING, value) }

    private val tokenLock = Mutex()
    private var tokens: RaskobkiTokens? = null
    private var syncedAt = 0L
    private var syncedRoute: RaskobkiProgressRoute? = null

    private val resultLock = Mutex()
    private val syncLock = Mutex()
    private var generation = 0L

    internal data class Session(val generation: Long, val uid: String?)

    @Serializable
    private data class PendingResult(
        val day: String,
        val releaseId: String,
        val artifactId: String,
        val contentRevision: Long,
        val scoringVersion: Long,
        val state: RaskobkiState,
    )

    @Synchronized
    internal fun session() = Session(generation, _account.value?.uid)

    @Synchronized
    private fun current(session: Session) = session.generation == generation && session.uid == _account.value?.uid

    internal val achievements = RaskobkiAchievements(prefs, ::current, ::idToken) { uid, releaseId ->
        prefs.contains(pendingKey(uid, releaseId))
    }
    private val achievementSync = Channel<Session>(Channel.CONFLATED)

    internal fun recordAchievements(
        session: Session, releaseId: String? = null, facts: Set<String> = emptySet(),
        activity: Boolean = false, evidence: RaskobkiReturnEvidence? = null,
    ) {
        val events = buildList {
            facts.forEach { add(RaskobkiAchievementEvent(releaseId, fact = it)) }
            if (activity) add(RaskobkiAchievementEvent(releaseId, activity = raskobkiToday().toString()))
            if (evidence != null) add(RaskobkiAchievementEvent(releaseId, evidence = evidence))
        }
        if (achievements.enqueue(session, events)) achievementSync.trySend(session)
    }
    internal val avatarRenderer = RaskobkiAvatarRenderer(context.applicationContext)
    internal val referrals = RaskobkiReferrals(prefs, ::current, ::idToken)

    internal suspend fun saveAvatar(session: Session, options: Map<String, Int>) = withContext(Dispatchers.IO) {
        val uid = checkNotNull(session.uid)
        syncLock.withLock {
            check(current(session))
            val token = checkNotNull(idToken(session))
            val path = "${BuildConfig.RASKOBKI_PROFILES_COLLECTION}/$uid"
            val snapshot = RaskobkiApi.readDocument(path, token)
            val updateTime = checkNotNull((snapshot["updateTime"] as? JsonPrimitive)?.contentOrNull)
            val existing = RaskobkiAvatarSettings.fromProfile(firestoreFields(snapshot["fields"] as? JsonObject))
            check(existing?.engine == null || existing.engine == RASKOBKI_AVATAR_ENGINE)
            val updated = RaskobkiAvatarSettings(existing?.seed, RASKOBKI_AVATAR_ENGINE, options)
            val fields = firestoreMap(buildJsonObject {
                put("avatar", buildJsonObject {
                    put("engine", RASKOBKI_AVATAR_ENGINE)
                    put("options", buildJsonObject { options.forEach { (key, value) -> put(key, value) } })
                })
            })
            check(current(session))
            RaskobkiApi.write(path, fields, token, updateTime)
            synchronized(this@RaskobkiRepository) {
                if (!current(session)) return@withLock
                val account = checkNotNull(_account.value)
                prefs.edit { putString(KEY_AVATAR, json.encodeToString(RaskobkiAvatarSettings.serializer(), updated)) }
                _account.value = account.copy(avatar = updated)
            }
        }
    }

    init {
        scope.launch {
            for (session in achievementSync) {
                delay(1_200)
                if (networkMonitor.current().type != NetworkType.NONE && current(session)) {
                    flushPending(session)
                    referrals.flush(session)
                    if (achievements.hasPending(session)) achievements.refresh(session, force = true)
                }
            }
        }
        scope.launch {
            networkMonitor.observe().collect { network ->
                if (network.type != NetworkType.NONE) {
                    val session = session()
                    flushPending(session)
                    referrals.flush(session)
                    if (achievements.hasPending(session)) achievements.refresh(session, force = true)
                }
            }
        }
    }

    // ---- Выпуски ----

    private fun parseConfig(data: String): RaskobkiConfig? =
        runCatching { json.decodeFromString<RaskobkiConfig>(data) }.getOrNull()
            ?.takeIf { it.progressRoute() != null && it.syncIntervalSeconds in 10..86400 }

    private inline fun <reified T> readSaved(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    internal suspend fun syncCatalog(
        afterMidnight: Boolean = false,
        manual: Boolean = false,
    ): RaskobkiCatalogSyncResult? = withContext(Dispatchers.IO) {
        if (manual) {
            if (!configLock.tryLock()) return@withContext null
        } else {
            configLock.lock()
        }
        try {
            val now = SystemClock.elapsedRealtime()
            val nightlyCheck = raskobkiToday().atStartOfDay(RaskobkiZone).plusSeconds(20).toInstant().toEpochMilli()
            val dueAfterMidnight = afterMidnight && lastCatalogRequest < nightlyCheck
            val tooSoon = if (manual) now < nextManualCatalogCheck else !dueAfterMidnight && now < nextCatalogCheck
            if (tooSoon) return@withContext null
            val previous = _catalog.value
            if (networkMonitor.current().type == NetworkType.NONE) {
                _catalogFailed.value = true
                return@withContext RaskobkiCatalogSyncResult.Failed
            }
            try {
                if (manual) nextManualCatalogCheck = now + RaskobkiManualSyncIntervalMillis
                lastCatalogRequest = System.currentTimeMillis()
                val confirmedRevision = prefs.getLong(CATALOG_CONFIG_KEY, 0).takeIf { it > 0 }
                val data = RaskobkiApi.catalog(previous.snapshot, confirmedRevision)
                val update = json.decodeFromString<RaskobkiCatalogUpdate>(data)
                val updated = update.config?.takeIf {
                    it.progressRoute() != null && it.syncIntervalSeconds in 10..86400 && it.revision >= _config.value.revision
                }
                synchronized(this@RaskobkiRepository) {
                    val catalog = update.applyTo(_catalog.value)
                    check(prefs.edit().apply {
                        putString(CATALOG_KEY, json.encodeToString(catalog))
                        if (updated != null) {
                            putString(KEY_CONFIG, json.encodeToString(updated))
                            putLong(CATALOG_CONFIG_KEY, updated.revision)
                        }
                    }.commit())
                    if (updated != null) _config.value = updated
                    _catalog.value = catalog
                }
                nextConfigCheck = SystemClock.elapsedRealtime() + CONFIG_REFRESH_MS
                _catalogFailed.value = false
                if (previous.snapshot != update.snapshot) RaskobkiCatalogSyncResult.Updated else RaskobkiCatalogSyncResult.Unchanged
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _catalogFailed.value = true
                logAdapterFailure("catalog", error)
                RaskobkiCatalogSyncResult.Failed
            } finally {
                nextCatalogCheck = SystemClock.elapsedRealtime() + _config.value.syncIntervalSeconds * 1_000L
            }
        } finally {
            configLock.unlock()
        }
    }

    @Synchronized
    internal fun markCatalogSectionSeen(partners: Boolean) {
        fun RaskobkiCatalog.seen() = if (partners) copy(newPartners = false) else copy(newDaily = false)
        val current = _catalog.value
        val updated = current.seen()
        if (updated != current) {
            prefs.edit { putString(CATALOG_KEY, json.encodeToString(updated)) }
            _catalog.value = updated
        }
        val debug = _debugNewReleases.value
        _debugNewReleases.value = if (partners) debug.copy(newPartners = false) else debug.copy(newDaily = false)
    }

    @Synchronized
    internal fun simulateNewReleases() {
        if (BuildConfig.DEBUG) _debugNewReleases.value = RaskobkiDebugBadges(newDaily = true, newPartners = true)
    }

    internal suspend fun refreshConfig() = withContext(Dispatchers.IO) {
        configLock.withLock {
            if (SystemClock.elapsedRealtime() >= nextConfigCheck && networkMonitor.current().type != NetworkType.NONE) {
                val data = runCatching { RaskobkiApi.config() }
                    .onFailure { logAdapterFailure("config", it) }.getOrNull()
                val updated = data?.let(::parseConfig)?.takeIf { it.revision >= _config.value.revision }
                    ?.copy(syncIntervalSeconds = _config.value.syncIntervalSeconds)
                if (data != null && updated == null) Log.w(TAG, "adapter config has an unsupported format")
                if (updated != null) synchronized(this@RaskobkiRepository) {
                    prefs.edit { putString(KEY_CONFIG, json.encodeToString(updated)) }
                    _config.value = updated
                }
                nextConfigCheck = SystemClock.elapsedRealtime() + if (updated != null) CONFIG_REFRESH_MS else SYNC_INTERVAL_MS
            }
            _config.value
        }
    }

    private fun decodeRelease(data: String, day: LocalDate): RaskobkiPuzzle? =
        runCatching { json.decodeFromString<RaskobkiServerRelease>(data).toPuzzle(day) }
            .onFailure { error ->
                if (BuildConfig.DEBUG) {
                    val message = "release $day decoding failed: ${error.javaClass.simpleName}, length=${data.length}, JSON=${data.trimStart().startsWith('{')}"
                    if (error is LinkageError) Log.w(TAG, message, error) else Log.w(TAG, message)
                }
            }.getOrNull()

    internal fun observePuzzle(day: LocalDate) = flow {
        emit(loadRelease("$day-q1", day))
    }

    private fun readSecrets(uid: String?): List<RaskobkiSecret> =
        uid?.let { readSaved<List<RaskobkiSecret>>("secret_collection_$it") }.orEmpty()

    private fun cachedRelease(id: String, day: LocalDate?, uid: String?): RaskobkiPuzzle? {
        val saved = readSaved<RaskobkiServerRelease>(gameKey(id, uid))
        val puzzle = saved?.let { runCatching { it.toPuzzle(LocalDate.parse(it.date), id) }.getOrNull() }
        if (puzzle != null || day == null || id != "$day-q1") return puzzle
        return prefs.getString(adapterPuzzleKey(day), null)?.let { decodeRelease(it, day) }
            ?: prefs.getString(puzzleKey(day), null)?.let {
                runCatching { parseRaskobkiPuzzle(json.parseToJsonElement(it).jsonObject) }.getOrNull()
            }?.takeIf { it.day == day }
    }

    private fun gameKey(id: String, uid: String?) =
        if (uid == null) "v2_game_$id" else "v2_secret_game_$uid/$id"

    internal fun cachedTotal(day: LocalDate): Int? = cachedRelease("$day-q1", day, null)?.total

    internal fun websiteFor(id: String, day: LocalDate?, secret: Boolean): String? =
        if (secret) _secrets.value.firstOrNull { it.card.releaseId == id }?.url
        else if (day != null && id == "$day-q1") "${BuildConfig.RASKOBKI_SITE_URL}/${BuildConfig.RASKOBKI_PLAY_PATH}/$day"
        else id.takeIf(RaskobkiReleaseId::matches)?.let { "${BuildConfig.RASKOBKI_SITE_URL}/$it" }

    internal suspend fun loadRelease(id: String, day: LocalDate? = null, secret: Boolean = false): RaskobkiLoad =
        withContext(Dispatchers.IO) {
            if (!RaskobkiReleaseId.matches(id)) return@withContext RaskobkiLoad.OnlyOnSite
            releaseLock.withLock {
                val session = session()
                val owner = session.uid.takeIf { secret }
                val entry = if (secret) _secrets.value.firstOrNull { it.card.releaseId == id } else null
                if (secret && (owner == null || entry == null)) return@withLock RaskobkiLoad.Failed
                if (_config.value.mode == RaskobkiMode.WEBSITE) return@withLock RaskobkiLoad.WebsiteMode
                val catalog = _catalog.value
                val record = day?.let { catalog.days[it.toString()] }
                val card = if (day != null) record?.card else catalog.partners[id]
                if (!secret && ((record != null && record.publicationStatus != "available") ||
                        (day == null && catalog.snapshot != null && card == null))) return@withLock RaskobkiLoad.OnlyOnSite
                val cached = cachedRelease(id, day, owner)
                if (cached != null) {
                    val presentation = if (day != null && !secret && !prefs.contains(gameKey(id, null))) {
                        cachedPresentation(day)
                    } else null
                    return@withLock RaskobkiLoad.Ready(presentation?.applyTo(cached) ?: cached)
                }
                try {
                    val data = if (entry == null) json.decodeFromString<RaskobkiServerRelease>(RaskobkiApi.release(id))
                        else secretResponse(entry.url, id).release
                    val fresh = checkNotNull(data.toPuzzle(day ?: LocalDate.parse(data.date), id))
                    synchronized(this@RaskobkiRepository) {
                        if (!current(session)) return@withLock RaskobkiLoad.Failed
                        if (_config.value.mode == RaskobkiMode.WEBSITE) return@withLock RaskobkiLoad.WebsiteMode
                        saveEdition(null, fresh, data, owner)
                    }
                    RaskobkiLoad.Ready(fresh)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    logAdapterFailure("v2 release", error)
                    if (!current(session)) return@withLock RaskobkiLoad.Failed
                    if (error is RaskobkiApiException && error.code == 404) RaskobkiLoad.OnlyOnSite else RaskobkiLoad.Failed
                }
            }
        }

    private fun secretResponse(url: String, expectedId: String? = null): RaskobkiSecretResponse {
        val response = json.decodeFromString<RaskobkiSecretResponse>(RaskobkiApi.importSecret(url))
        val direct = java.net.URI(response.url)
        check(RaskobkiReleaseId.matches(response.releaseId) && response.releaseId == (expectedId ?: response.releaseId) &&
            direct.scheme == "https" && direct.rawAuthority == RASKOBKI_SITE_AUTHORITY &&
            direct.rawPath == "/${response.releaseId}" && direct.rawQuery == null && direct.rawFragment == null)
        return response
    }

    internal suspend fun importSecret(url: String): RaskobkiSecretImport = withContext(Dispatchers.IO) {
        val session = session()
        val owner = session.uid ?: return@withContext RaskobkiSecretImport.SignIn
        if (url.length !in 1..2048) return@withContext RaskobkiSecretImport.Invalid
        releaseLock.withLock {
            try {
                val response = secretResponse(url)
                val id = response.releaseId
                val fresh = checkNotNull(response.release.toPuzzle(LocalDate.parse(response.release.date), id))
                synchronized(this@RaskobkiRepository) {
                    if (!current(session)) return@withLock RaskobkiSecretImport.SignIn
                    val existing = _secrets.value.firstOrNull { it.card.releaseId == id }
                    val partner = fresh.partnership
                    val card = RaskobkiCatalogCard(id, "event", partner?.eventName.orEmpty(), fresh.day.toString(),
                        partner?.partnerName, fresh.cardImage, contentRevision = fresh.contentRevision)
                    val records = listOf(RaskobkiSecret(card, response.url, existing?.addedAt ?: System.currentTimeMillis())) +
                        _secrets.value.filterNot { it.card.releaseId == id }
                    saveEdition(cachedRelease(id, null, owner), fresh, response.release, owner)
                    prefs.edit { putString("secret_collection_$owner", json.encodeToString(records)) }
                    _secrets.value = records
                }
                RaskobkiSecretImport.Added(id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RaskobkiApiException) {
                logAdapterFailure("secret link import", error)
                when (error.code) {
                    400 -> RaskobkiSecretImport.Invalid
                    404 -> RaskobkiSecretImport.Unavailable
                    else -> RaskobkiSecretImport.Failed
                }
            } catch (_: Exception) {
                RaskobkiSecretImport.Failed
            }
        }
    }

    private fun cachedPresentation(day: LocalDate): RaskobkiPresentation? =
        prefs.getString(presentationKey(day), null)?.takeIf { it.isNotEmpty() }?.let {
            runCatching { json.decodeFromString<RaskobkiPresentation>(it) }.getOrNull()
        }

    /** Картинка выпуска (SVG-файл); null — у выпуска её нет или не скачалась. */
    suspend fun cardArt(puzzle: RaskobkiPuzzle, downloadMissing: Boolean = true): java.io.File? = withContext(Dispatchers.IO) {
        val url = puzzle.cardImage ?: return@withContext null
        val file = java.io.File(artDir, "${puzzle.day}-${puzzle.contentRevision}-${sha256(url)}.svg")
        if (file.exists() && file.length() > 0) return@withContext file
        if (!downloadMissing) return@withContext null
        val downloaded = runCatching {
            val bytes = RaskobkiApi.download(url, MAX_ART_BYTES)
            // Ждём именно SVG: что-то другое показывать не будем
            if (!String(bytes, 0, minOf(bytes.size, 512)).contains("<svg")) return@runCatching null
            artDir.mkdirs()
            val temp = java.io.File.createTempFile("raskobki-", ".tmp", artDir)
            try {
                temp.writeBytes(bytes)
                if (temp.renameTo(file) || file.isFile) file else null
            } finally {
                temp.delete()
            }
        }.getOrNull()
        downloaded ?: java.io.File(artDir, "${puzzle.day}.svg").takeIf {
            puzzle.puzzleId == "${puzzle.day}-q1" && it.isFile && it.length() > 0
        }
    }

    // ---- Прогресс ----

    private fun progressOwner(uid: String?) = uid?.let { "uid/$it" } ?: "guest"

    private fun releaseProgressPrefix(uid: String?) = "release_state_${progressOwner(uid)}/"
    private fun readReleaseProgress(uid: String?): Map<String, RaskobkiState> {
        val prefix = releaseProgressPrefix(uid)
        return prefs.all.keys.filter { it.startsWith(prefix) }.mapNotNull { key ->
            readSaved<RaskobkiState>(key)?.let { key.removePrefix(prefix) to it }
        }.toMap()
    }

    internal fun stateFor(puzzle: RaskobkiPuzzle): RaskobkiState? =
        if (puzzle.puzzleId == "${puzzle.day}-q1") _progress.value[puzzle.day] else _releaseProgress.value[puzzle.puzzleId]

    private fun storeReleaseState(id: String, state: RaskobkiState) {
        _releaseProgress.value += id to state
        prefs.edit { putString(releaseProgressPrefix(_account.value?.uid) + id, json.encodeToString(state)) }
    }

    private fun editionKey(id: String) = "progress_edition_${progressOwner(_account.value?.uid)}/$id"

    private fun saveEdition(old: RaskobkiPuzzle?, fresh: RaskobkiPuzzle, data: RaskobkiServerRelease, owner: String?) {
        val state = stateFor(fresh)
        val id = fresh.puzzleId
        val knownRevision = old?.contentRevision ?: prefs.getLong(editionKey(id), 0)
        if (state?.c == true && old != null && old.contentRevision != fresh.contentRevision) return
        val replacement = state?.takeIf { !it.c && knownRevision != fresh.contentRevision &&
            (it.s.isNotEmpty() || it.h.isNotEmpty() || it.rv.isNotEmpty() || it.w > 0) }?.let {
            val knownScoring = old?.scoringVersion ?: prefs.getLong("scoring_${editionKey(id)}", 0)
            if (knownScoring > 0 && knownScoring != fresh.scoringVersion) {
                prefs.edit { putString("archived_attempt_${editionKey(id)}/$knownRevision", json.encodeToString(it)) }
                RaskobkiState()
            } else transferRaskobkiState(old, fresh, it)
        }
        if (replacement != null) {
            if (id == "${fresh.day}-q1") storeLocal(fresh.day, replacement) else storeReleaseState(id, replacement)
            _account.value?.uid?.let { uid ->
                // Не отправляем старую редакцию после того, как локальное прохождение перенесено.
                prefs.edit { remove(pendingKey(uid, id)) }
                _pendingReleases.value = pendingReleaseIds(uid)
            }
        }
        prefs.edit {
            putString(gameKey(id, owner), json.encodeToString(data))
            if (state == null || !state.c) {
                putLong(editionKey(id), fresh.contentRevision)
                putLong("scoring_${editionKey(id)}", fresh.scoringVersion)
                if (replacement != null) putBoolean("migrated_${editionKey(id)}", true)
            }
        }
    }

    @Synchronized
    internal fun save(session: Session, puzzle: RaskobkiPuzzle, state: RaskobkiState): Boolean {
        if (!current(session)) return false
        val daily = puzzle.puzzleId == "${puzzle.day}-q1"
        val previousState = if (daily) local[puzzle.day] else _releaseProgress.value[puzzle.puzzleId]
        val merged = previousState?.let { mergeStates(it, state) } ?: state
        if (merged == previousState || merged == RaskobkiState()) return true
        if (daily) storeLocal(puzzle.day, merged) else storeReleaseState(puzzle.puzzleId, merged)
        val uid = session.uid
        prefs.edit {
            putLong(editionKey(puzzle.puzzleId), puzzle.contentRevision)
            putLong("scoring_${editionKey(puzzle.puzzleId)}", puzzle.scoringVersion)
            if (uid != null) {
                val key = pendingKey(uid, puzzle.puzzleId)
                val previous = readPending(key)
                val outgoing = merged.copy(x = emptyMap(), a = emptyList())
                val snapshot = PendingResult(
                    puzzle.day.toString(), puzzle.puzzleId, puzzle.artifactId,
                    puzzle.contentRevision, puzzle.scoringVersion,
                    previous?.takeIf { it.contentRevision == puzzle.contentRevision }?.let { mergeStates(it.state, outgoing) } ?: outgoing,
                )
                putString(key, json.encodeToString(PendingResult.serializer(), snapshot))
            }
        }
        if (uid != null) _pendingReleases.value += puzzle.puzzleId
        publish()
        return true
    }

    /** Немедленно отправить уже сохранённые записи текущего аккаунта. */
    internal fun push(session: Session) {
        if (session.uid != null) scope.launch { flushPending(session) }
    }

    private fun publish() {
        _progress.value = mergeWithResults(results, local)
    }

    private fun pendingKey(uid: String, releaseId: String = "") = "$PENDING_PREFIX$uid/$releaseId"

    private fun readPending(key: String): PendingResult? = prefs.getString(key, null)?.let {
        runCatching { json.decodeFromString(PendingResult.serializer(), it) }.getOrNull()
    }

    private fun pendingKeys(uid: String): List<String> =
        prefs.all.keys.filter { it.startsWith(pendingKey(uid)) }

    private fun pendingReleaseIds(uid: String): Set<String> =
        pendingKeys(uid).mapTo(mutableSetOf()) { it.removePrefix(pendingKey(uid)) }

    private fun activeProgressRoute(): RaskobkiProgressRoute? =
        _config.value.takeIf { it.mode == RaskobkiMode.NATIVE }?.progressRoute()

    private suspend fun flushPending(session: Session) {
        if (session.uid == null || !current(session) || pendingKeys(session.uid).isEmpty()) return
        refreshConfig()
        val route = activeProgressRoute() ?: return
        resultLock.withLock { flushPending(session, route) }
    }

    private suspend fun flushPending(session: Session, route: RaskobkiProgressRoute) {
        val uid = session.uid ?: return
        if (!current(session) || activeProgressRoute() != route) return
        val keys = pendingKeys(uid)
        if (keys.isEmpty()) return
        val token = idToken(session) ?: return
        var completedRelease: String? = null
        for (key in keys) {
            if (!current(session)) break
            val pending = readPending(key) ?: continue
            try {
                val day = LocalDate.parse(pending.day)
                val path = route.releaseDocument(uid, pending.releaseId) ?: continue
                val merged = pushNow(session, uid, token, pending, route, path) ?: continue
                synchronized(this@RaskobkiRepository) {
                    if (current(session) && activeProgressRoute() == route) {
                        if (readPending(key) == pending) prefs.edit { remove(key) }
                        _pendingReleases.value = pendingReleaseIds(uid)
                        mergeCloudRelease(pending.releaseId, day, merged)
                        referrals.record(uid, pending.releaseId, merged.c)
                        if (merged.c) completedRelease = pending.releaseId
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("save result", error)
            }
        }
        completedRelease?.let { releaseId ->
            scope.launch {
                referrals.flush(session)
                achievements.refresh(session, force = true, releaseId = releaseId)
            }
        }
    }

    private fun pushNow(
        session: Session, uid: String, token: String, pending: PendingResult, route: RaskobkiProgressRoute, path: String,
    ): RaskobkiState? {
        repeat(MAX_WRITE_ATTEMPTS) { attempt ->
            if (!current(session) || activeProgressRoute() != route) return null
            val snapshot = try {
                RaskobkiApi.readDocument(path, token)
            } catch (error: RaskobkiApiException) {
                if (error.code == 404) null else throw error
            }
            val existing = firestoreFields(snapshot?.get("fields") as? JsonObject)
            val state = pending.state
            val revision = existing.number("contentRevision")
            if (revision > 0 && revision != pending.contentRevision) return null
            val merged = if (snapshot == null) state else mergeStates(state, parsePlayerResult(existing))
            val fields = playerResultFields(uid, pending, merged, existing)
            val currentFields = snapshot?.get("fields") as? JsonObject
            if (currentFields.orEmpty().filterKeys { it in fields } != fields) {
                val updateTime = (snapshot?.get("updateTime") as? JsonPrimitive)?.contentOrNull
                if (!current(session) || activeProgressRoute() != route) return null
                try {
                    RaskobkiApi.write(path, fields, token, updateTime)
                } catch (error: RaskobkiApiException) {
                    if (attempt + 1 == MAX_WRITE_ATTEMPTS) throw error
                    val concurrentUpdate = error.code == 403 && runCatching {
                        RaskobkiApi.readDocument(path, token)["updateTime"]?.jsonPrimitive?.contentOrNull
                            ?.let { it != updateTime } ?: false
                    }.getOrDefault(false)
                    if (error.status !in WRITE_CONFLICTS && !concurrentUpdate) throw error
                    return@repeat
                }
            }
            return merged
        }
        return null
    }

    private fun playerResultFields(
        uid: String,
        pending: PendingResult,
        merged: RaskobkiState,
        existing: JsonObject,
    ): JsonObject {
        val day = LocalDate.parse(pending.day)
        val daily = pending.releaseId == "$day-q1"
        val streak = if (daily && merged.c && merged.completedAt?.let {
                Instant.ofEpochMilli(it).atZone(RaskobkiZone).toLocalDate() == day
            } == true
        ) raskobkiStreak(_progress.value + (day to merged), day, _catalog.value.skippedDays).size.toLong() else 0L
        val metadata = buildJsonObject {
            put("schemaVersion", 2)
            put("uid", uid)
            put("releaseId", pending.releaseId)
            put("slot", (existing["slot"] as? JsonPrimitive)?.longOrNull ?: 0)
            put("releaseKind", if (daily) "daily" else "partner")
            if (daily) put("dayKey", day.toString()) else put("dayKey", JsonNull)
            put("artifactId", existing.text("artifactId").ifBlank { pending.artifactId })
            put("contentRevision", maxOf(pending.contentRevision, existing.number("contentRevision")))
            put("scoringVersion", maxOf(pending.scoringVersion, existing.number("scoringVersion")))
            put("status", if (merged.c) "completed" else "in_progress")
            put("solvedNodeIds", strings(merged.s))
            put("hintedNodeIds", strings(merged.h))
            put("revealedNodeIds", strings(merged.rv))
            put("assistedNodeIds", strings((existing.stringList("assistedNodeIds") + merged.h + merged.rv).distinct()))
            put("peekHintCount", (merged.h + merged.paidHints).distinct().size)
            put("revealHintCount", (merged.rv + merged.paidReveals).distinct().size)
            if ("events" !in existing) put("events", JsonArray(emptyList()))
            put("score", maxOf(existing.number("score"), if (pending.state.c) pending.state.score.toLong() else 0L))
            put("wrongAttempts", merged.w)
            put("elapsedMs", maxOf(existing.number("elapsedMs"), merged.e * 1000))
            put("streakLength", maxOf(existing.number("streakLength"), streak))
            if ("visibility" !in existing) put("visibility", "public")
        }
        val completedAt = merged.completedAt?.takeIf { merged.c }
        val timeField = if (completedAt == null) jsonToFirestore(JsonNull) else buildJsonObject {
            put("timestampValue", Instant.ofEpochMilli(completedAt).toString())
        }
        return JsonObject(firestoreMap(metadata) + ("completedAt" to timeField))
    }

    private fun parsePlayerResult(record: JsonObject) = RaskobkiState(
        s = record.stringList("solvedNodeIds"),
        h = record.stringList("hintedNodeIds"),
        rv = record.stringList("revealedNodeIds"),
        w = record.number("wrongAttempts").toInt(),
        e = record.number("elapsedMs") / 1000,
        completedAt = millis(record["completedAt"]),
        c = record.text("status") == "completed",
    )

    private fun mergeCloudRelease(id: String, day: LocalDate, state: RaskobkiState) {
        if (id == "$day-q1") mergeCloudState(day, state)
        else storeReleaseState(id, _releaseProgress.value[id]?.let { mergeStates(it, state) } ?: state)
    }

    @Synchronized
    private fun mergeCloudState(day: LocalDate, state: RaskobkiState) {
        val current = local[day]
        val merged = current?.let { mergeStates(it, state) } ?: state
        if (merged != current) storeLocal(day, merged)
    }

    private fun storeLocal(day: LocalDate, state: RaskobkiState) {
        local = local + (day to state)
        prefs.edit { putString(stateKey(day), json.encodeToString(RaskobkiState.serializer(), state)) }
        publish()
    }

    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private fun readProgress(): Map<LocalDate, RaskobkiState> {
        val entries = prefs.all
        val keyed = entries.filterKeys { it.startsWith(DAILY_STATE_PREFIX) && it.endsWith("-q1") }
            .mapKeys { it.key.removeSuffix("-q1") }
        return parseSavedStates(entries, STATE_PREFIX) + parseSavedStates(keyed, DAILY_STATE_PREFIX)
    }

    /** Результаты аккаунта лежат на телефоне: после запуска они видны сразу, без ответа сервера. */
    private fun saveResults(values: Map<LocalDate, RaskobkiState>) = prefs.edit {
        prefs.all.keys.filter { it.startsWith(RESULT_PREFIX) }.forEach(::remove)
        values.forEach { (day, state) -> putString("$RESULT_PREFIX$day", json.encodeToString(RaskobkiState.serializer(), state)) }
        putBoolean(KEY_RESULTS_SAVED, true)
    }

    // ---- Аккаунт ----

    suspend fun sendSignInMail(email: String) = withContext(Dispatchers.IO) {
        RaskobkiApi.sendSignInMail(email)
        pendingEmail = email
    }

    suspend fun signIn(email: String, oobCode: String) = withContext(Dispatchers.IO) {
        val previous = session()
        val signedIn = RaskobkiApi.signIn(email, oobCode)
        check(signedIn.uid.isNotBlank() && signedIn.idToken.isNotBlank() && signedIn.refreshToken.isNotBlank())
        synchronized(this@RaskobkiRepository) {
            if (!current(previous)) return@withContext
            if (previous.uid != null && previous.uid != signedIn.uid) clearSession()
            generation++
            store(signedIn)
            pendingEmail = null
            prefs.edit {
                putString(KEY_UID, signedIn.uid)
                putString(KEY_EMAIL, email)
                if (previous.uid != signedIn.uid) {
                    remove(KEY_NAME)
                    remove(KEY_AVATAR)
                }
            }
            _ready.value = false
            _account.value = readAccount()
            _releaseProgress.value = readReleaseProgress(signedIn.uid)
            _secrets.value = readSecrets(signedIn.uid)
            _pendingReleases.value = pendingReleaseIds(signedIn.uid)
            syncedAt = 0L
            pendingKeys(signedIn.uid).mapNotNull(::readPending).forEach { pending ->
                mergeCloudRelease(pending.releaseId, LocalDate.parse(pending.day), pending.state)
            }
        }
        runCatching { sync() }
    }

    @Synchronized
    fun signOut() = clearSession()

    private fun clearSession() {
        generation++
        tokens = null
        syncedAt = 0L
        local = emptyMap()
        results = emptyMap()
        publish()
        _account.value = null
        _releaseProgress.value = readReleaseProgress(null)
        _secrets.value = emptyList()
        _pendingReleases.value = emptySet()
        _ready.value = true
        prefs.edit {
            prefs.all.keys.filter { it.startsWith(STATE_PREFIX) || it.startsWith(DAILY_STATE_PREFIX) || it.startsWith(RESULT_PREFIX) }
                .forEach(::remove)
            remove(KEY_RESULTS_SAVED)
            remove(KEY_UID)
            remove(KEY_EMAIL)
            remove(KEY_NAME)
            remove(KEY_AVATAR)
            remove(KEY_TOKEN)
        }
    }

    /** Подтянуть данные аккаунта не чаще раза в [SYNC_INTERVAL_MS]. Повтор отправки не зависит от этого интервала. */
    suspend fun sync() = withContext(Dispatchers.IO) {
        val session = session()
        refreshConfig()
        val route = activeProgressRoute()
        if (route != null) push(session)
        syncLock.withLock {
            try {
                if (route != null) syncNow(session, route)
            } finally {
                synchronized(this@RaskobkiRepository) {
                    if (current(session)) _ready.value = true
                }
            }
        }
    }

    private suspend fun syncNow(session: Session, route: RaskobkiProgressRoute) {
        val uid = session.uid ?: return
        synchronized(this) {
            if (!current(session) || activeProgressRoute() != route ||
                syncedRoute == route && syncedAt != 0L && SystemClock.elapsedRealtime() - syncedAt < SYNC_INTERVAL_MS
            ) return
            if (_account.value == null) return
        }
        val parent = route.parent(uid) ?: return
        val token = idToken(session) ?: return
        val profile = try {
            RaskobkiApi.document("${BuildConfig.RASKOBKI_PROFILES_COLLECTION}/$uid", token)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logAdapterFailure("public profile", error)
            null
        }
        if (profile != null) {
            val name = profile.text("displayName").takeIf { it.isNotBlank() }
            val avatar = RaskobkiAvatarSettings.fromProfile(profile)
            val cachedAvatar = avatar?.let { json.encodeToString(RaskobkiAvatarSettings.serializer(), it) }
            synchronized(this) {
                if (!current(session) || activeProgressRoute() != route) return
                val account = _account.value ?: return
                prefs.edit {
                    if (name != null) putString(KEY_NAME, name)
                    putString(KEY_AVATAR, cachedAvatar)
                }
                _account.value = account.copy(name = name ?: account.name, avatar = avatar)
            }
        }
        val canonical = runCatching { RaskobkiApi.collection(parent, route.results, token) }
            .onFailure { logFailure("player results", it) }.getOrThrow()
        if (!current(session) || activeProgressRoute() != route) return
        val canonicalStates = playerResults(canonical).toMutableMap()
        val original = checkNotNull(RaskobkiConfig.BuiltIn.progressRoute())
        if (route != original) {
            val previousResults = runCatching { RaskobkiApi.collection(checkNotNull(original.parent(uid)), original.results, token) }
                .onFailure { logFailure("previous player results", it) }.getOrDefault(emptyMap())
            playerResults(previousResults).forEach { (day, state) ->
                canonicalStates[day] = canonicalStates[day]?.let { mergeStates(state, it) } ?: state
            }
        }
        val cloud = runCatching {
            RaskobkiApi.collection(
                "${BuildConfig.RASKOBKI_LEGACY_PRIVATE_COLLECTION}/$uid", BuildConfig.RASKOBKI_LEGACY_PROGRESS_COLLECTION, token,
            )
        }
            .onFailure { logFailure("legacy progress", it) }.getOrDefault(emptyMap())
        val published = runCatching {
            RaskobkiApi.collection(
                "${BuildConfig.RASKOBKI_LEGACY_PUBLIC_COLLECTION}/$uid", BuildConfig.RASKOBKI_LEGACY_RESULTS_COLLECTION, token,
            )
        }
            .onFailure { logFailure("legacy results", it) }.getOrNull()
        val legacyResults = published?.mapNotNull { (id, result) ->
            val day = runCatching { LocalDate.parse(id.take(DATE_LENGTH)) }.getOrNull() ?: return@mapNotNull null
            day to RaskobkiState(
                h = result.stringList("peekHintNodeIds"),
                rv = result.stringList("revealHintNodeIds"),
                w = result.number("wrongAttempts").toInt(),
                e = result.number("elapsedSeconds"),
                completedAt = millis(result["completedAt"]),
                c = true,
            )
        }?.toMap()

        synchronized(this) {
            if (!current(session) || activeProgressRoute() != route) return
            canonicalStates.forEach(::mergeCloudState)
            canonical.forEach { (id, value) ->
                if (RaskobkiReleaseId.matches(id) && value.text("releaseKind") == "partner" && compatibleCloudEdition(id, value)) {
                    val state = parsePlayerResult(value)
                    storeReleaseState(id, _releaseProgress.value[id]?.let { mergeStates(it, state) } ?: state)
                }
            }
            cloud.values.forEach { record ->
                val day = runCatching { LocalDate.parse(record.text("dayKey")) }.getOrNull() ?: return@forEach
                val state = parseCloudState(record["state"] as? JsonObject ?: return@forEach)
                if (day !in canonicalStates && "$day-q1" !in canonical && !prefs.contains("migrated_${editionKey("$day-q1")}")) {
                    mergeCloudState(day, state)
                }
            }
            results = (legacyResults ?: results).filterKeys { it !in canonicalStates }
            saveResults(results)
            publish()
            syncedAt = SystemClock.elapsedRealtime()
            syncedRoute = route
        }
    }

    @Synchronized
    private fun playerResults(records: Map<String, JsonObject>): Map<LocalDate, RaskobkiState> =
        records.mapNotNull { (id, record) ->
            val day = runCatching { LocalDate.parse(record.text("dayKey")) }.getOrNull() ?: return@mapNotNull null
            if (id != "$day-q1" || record.text("releaseKind") != "daily" || !compatibleCloudEdition(id, record)) return@mapNotNull null
            day to parsePlayerResult(record)
        }.toMap()

    private fun compatibleCloudEdition(id: String, record: JsonObject): Boolean {
        val localRevision = prefs.getLong(editionKey(id), 0)
        val revision = record.number("contentRevision")
        return localRevision == 0L || localRevision == revision || record.text("status") == "completed"
    }

    /** В журнал идут только код и текст ошибки сервера. */
    private fun logFailure(what: String, error: Throwable) {
        val code = (error as? RaskobkiApiException)?.code
        Log.w(TAG, "sync $what failed: $code ${error.javaClass.simpleName} ${error.message}")
    }

    private fun logAdapterFailure(what: String, error: Throwable) {
        val reason = (error as? RaskobkiApiException)?.let { "HTTP ${it.code}" } ?: error.javaClass.simpleName
        Log.w(TAG, "adapter $what failed: $reason")
    }

    private fun readAccount(): RaskobkiAccount? {
        val uid = prefs.getString(KEY_UID, null) ?: return null
        val avatar = prefs.getString(KEY_AVATAR, null)?.let {
            runCatching { json.decodeFromString<RaskobkiAvatarSettings>(it) }.getOrNull()
        }
        return RaskobkiAccount(uid, prefs.getString(KEY_EMAIL, null).orEmpty(), prefs.getString(KEY_NAME, null), avatar)
    }

    private fun parseCloudState(state: JsonObject) = RaskobkiState(
        s = state.stringList("s"),
        h = state.stringList("h"),
        rv = state.stringList("rv"),
        x = (state["x"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap(),
        a = state.stringList("a"),
        w = state.number("w").toInt(),
        e = state.number("e"),
        completedAt = millis(state["completedAt"]),
        c = (state["c"] as? JsonPrimitive)?.booleanOrNull == true,
    )

    private fun JsonObject.stringList(key: String): List<String> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun JsonObject.number(key: String): Long =
        (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: 0

    private fun millis(value: JsonElement?): Long? {
        val primitive = value as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        return primitive.longOrNull ?: runCatching { Instant.parse(primitive.content).toEpochMilli() }.getOrNull()
    }

    // ---- Токены ----

    private suspend fun idToken(session: Session): String? = tokenLock.withLock {
        val uid = session.uid ?: return@withLock null
        val refresh = synchronized(this@RaskobkiRepository) {
            if (!current(session)) return@withLock null
            tokens?.takeIf { it.uid == uid && it.expiresAt > System.currentTimeMillis() + TOKEN_MARGIN_MS }
                ?.let { return@withLock it.idToken }
            tokens?.takeIf { it.uid == uid }?.refreshToken ?: readRefreshToken() ?: return@withLock null
        }
        val fresh = try {
            RaskobkiApi.refresh(refresh)
        } catch (error: RaskobkiApiException) {
            synchronized(this@RaskobkiRepository) {
                if (current(session) && error.message in REVOKED_TOKEN_ERRORS) clearSession()
            }
            return@withLock null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return@withLock null
        }
        synchronized(this@RaskobkiRepository) {
            if (!current(session) || fresh.uid != uid || fresh.idToken.isBlank() || fresh.refreshToken.isBlank()) {
                return@withLock null
            }
            store(fresh)
            fresh.idToken
        }
    }

    private fun store(value: RaskobkiTokens) {
        val protectedToken = encrypt(value.refreshToken)
        prefs.edit { putString(KEY_TOKEN, protectedToken) }
        tokens = value
    }

    private fun readRefreshToken(): String? =
        prefs.getString(KEY_TOKEN, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    /** Для вариантов написания маски недостаточно: просим канонический ответ по хешу принятого ввода. */
    internal fun answerAccepted(session: Session, puzzle: RaskobkiPuzzle, node: RaskobkiNode, raw: String) {
        val hash = sha256(normalizeAnswer(raw, PUBLIC_RELEASE_SCHEMA))
        if (puzzle.schemaVersion == PUBLIC_RELEASE_SCHEMA && hash == node.hashes.firstOrNull()) return
        scope.launch {
            val answer = canonicalAnswer(session, buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("nodeId", node.id)
                put("purpose", "alias")
                put("matchedHash", hash)
            }) ?: return@launch
            mergeCanonicalAnswers(session, puzzle, mapOf(node.id to answer))
        }
    }

    internal suspend fun reveal(session: Session, puzzle: RaskobkiPuzzle, nodeId: String, solved: List<String>): String? =
        withContext(Dispatchers.IO) {
            canonicalAnswer(session, buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("nodeId", nodeId)
                put("purpose", "hint")
                put("solvedNodeIds", strings(solved.distinct().take(256)))
            })
        }

    internal fun restoreSolvedAnswers(session: Session, puzzle: RaskobkiPuzzle, solved: List<String>, answers: Map<String, String>) {
        if (session.uid == null) return
        val missing = solved.filter { answers[it].isNullOrBlank() }.distinct().take(256)
        if (missing.isEmpty()) return
        scope.launch {
            val token = idToken(session) ?: return@launch
            val data = buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("purpose", "solved")
                put("nodeIds", strings(missing))
            }
            runCatching { RaskobkiApi.call(BuildConfig.RASKOBKI_CANONICAL_FUNCTION, data, token) }
                .onFailure { logFailure("restore answers", it) }.getOrNull()
                ?.let { response ->
                    val restored = (response["answers"] as? JsonObject).orEmpty().filterKeys { it in missing }
                        .mapValues { (_, value) -> (value as? JsonPrimitive)?.contentOrNull.orEmpty() }
                    mergeCanonicalAnswers(session, puzzle, restored)
                }
        }
    }

    private suspend fun canonicalAnswer(session: Session, data: JsonObject): String? {
        val token = idToken(session)
        if (!current(session)) return null
        return runCatching { RaskobkiApi.call(BuildConfig.RASKOBKI_CANONICAL_FUNCTION, data, token).text("answer") }
            .onFailure { logFailure("canonical answer", it) }.getOrNull()
            ?.takeIf { it.isNotBlank() && current(session) }
    }

    @Synchronized
    private fun mergeCanonicalAnswers(session: Session, puzzle: RaskobkiPuzzle, answers: Map<String, String>) {
        if (!current(session)) return
        val state = stateFor(puzzle) ?: return
        val resolved = answers.filter { (id, answer) -> id in state.s && answer.isNotBlank() }
        if (resolved.isNotEmpty()) {
            val updated = state.copy(x = state.x + resolved)
            if (puzzle.puzzleId == "${puzzle.day}-q1") storeLocal(puzzle.day, updated)
            else storeReleaseState(puzzle.puzzleId, updated)
        }
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Картинки выпусков — небольшие SVG; больше — что-то не то. */
    private val MAX_ART_BYTES = 512 * 1024

    private fun puzzleKey(day: LocalDate) = "$PUZZLE_PREFIX$day"
    private fun adapterPuzzleKey(day: LocalDate) = "adapter_puzzle_$day"
    private fun presentationKey(day: LocalDate) = "adapter_presentation_$day"
    private fun stateKey(day: LocalDate) = "$DAILY_STATE_PREFIX$day-q1"

    private companion object {
        val RASKOBKI_SITE_AUTHORITY = checkNotNull(java.net.URI(BuildConfig.RASKOBKI_SITE_URL).rawAuthority)
        const val TAG = "Raskobki"
        const val PREFS = "raskobki"
        const val CATALOG_KEY = "v2_catalog"
        const val CATALOG_CONFIG_KEY = "v2_catalog_config_revision"
        const val PUZZLE_PREFIX = "puzzle_"
        const val STATE_PREFIX = "state_"
        const val DAILY_STATE_PREFIX = "daily_release_state_"
        const val PENDING_PREFIX = "outgoing_result_"
        const val CONFIG_REFRESH_MS = 15 * 60_000L
        const val KEY_CONFIG = "adapter_config"
        const val RESULT_PREFIX = "result_"
        const val KEY_RESULTS_SAVED = "results_saved"
        const val KEY_PENDING = "pending_email"
        const val KEY_UID = "uid"
        const val KEY_EMAIL = "email"
        const val KEY_NAME = "name"
        const val KEY_AVATAR = "avatar"
        const val KEY_TOKEN = "refresh_token"
        const val KEY_BRACKET_COLOR = "bracket_color"
        const val KEY_ANSWER_COLOR = "answer_color"
        const val DATE_LENGTH = 10
        const val SYNC_INTERVAL_MS = 5 * 60_000L
        const val MAX_WRITE_ATTEMPTS = 3
        val WRITE_CONFLICTS = setOf("ABORTED", "FAILED_PRECONDITION", "ALREADY_EXISTS")
        const val TOKEN_MARGIN_MS = 60_000L
        val REVOKED_TOKEN_ERRORS = setOf("TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "USER_DISABLED", "USER_NOT_FOUND")
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "remember_raskobki_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val json = Json { ignoreUnknownKeys = true }
    }
}
