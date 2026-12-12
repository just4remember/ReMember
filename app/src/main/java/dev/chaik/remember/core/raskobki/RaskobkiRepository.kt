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
    private class PresentationCheck(val lock: Mutex = Mutex(), var retryAt: Long = 0)
    private val presentationChecks = mutableMapOf<LocalDate, PresentationCheck>()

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
            val path = "public_profiles/$uid"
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
        runCatching { json.decodeFromString<RaskobkiConfig>(data) }.getOrNull()?.takeIf { it.progressRoute() != null }

    internal suspend fun refreshConfig() = withContext(Dispatchers.IO) {
        configLock.withLock {
            if (SystemClock.elapsedRealtime() >= nextConfigCheck && networkMonitor.current().type != NetworkType.NONE) {
                val data = runCatching { RaskobkiApi.config() }
                    .onFailure { logAdapterFailure("config", it) }.getOrNull()
                val updated = data?.let(::parseConfig)
                if (data != null && updated == null) Log.w(TAG, "adapter config has an unsupported format")
                if (updated != null) synchronized(this@RaskobkiRepository) {
                    prefs.edit { putString(KEY_CONFIG, data) }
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
        val load = puzzle(day)
        emit(load)
        if (load is RaskobkiLoad.Ready) {
            val updated = refreshCachedPresentation(load.puzzle)
            if (updated != null && updated != load.puzzle) emit(RaskobkiLoad.Ready(updated))
        }
    }

    private suspend fun refreshCachedPresentation(puzzle: RaskobkiPuzzle): RaskobkiPuzzle? = withContext(Dispatchers.IO) {
        val day = puzzle.day
        val key = presentationKey(day)
        if (prefs.contains(key)) return@withContext cachedPresentation(day)?.applyTo(puzzle)
        val check = synchronized(presentationChecks) {
            presentationChecks.getOrPut(day) { PresentationCheck() }
        }
        check.lock.withLock {
            if (prefs.contains(key)) return@withLock cachedPresentation(day)?.applyTo(puzzle)
            val now = SystemClock.elapsedRealtime()
            if (now < check.retryAt || _config.value.mode == RaskobkiMode.WEBSITE ||
                networkMonitor.current().type == NetworkType.NONE
            ) return@withLock null

            check.retryAt = now + SYNC_INTERVAL_MS
            val data = try {
                RaskobkiApi.release(day)
            } catch (error: java.io.IOException) {
                logAdapterFailure("release presentation", error)
                return@withLock null
            }
            val fresh = decodeRelease(data, day)?.takeIf { it.puzzleId == puzzle.puzzleId } ?: return@withLock null
            val presentation = RaskobkiPresentation(fresh.cardText, fresh.partnership)
            synchronized(this@RaskobkiRepository) {
                if (_config.value.mode == RaskobkiMode.WEBSITE) return@withLock null
                // Обновляем только оформление. Старое дерево и идентификаторы прогресса сохраняются.
                prefs.edit { putString(key, json.encodeToString(RaskobkiPresentation.serializer(), presentation)) }
            }
            presentation.applyTo(puzzle)
        }
    }

    private fun cachedPresentation(day: LocalDate): RaskobkiPresentation? =
        prefs.getString(presentationKey(day), null)?.takeIf { it.isNotEmpty() }?.let {
            runCatching { json.decodeFromString<RaskobkiPresentation>(it) }.getOrNull()
        }

    suspend fun puzzle(day: LocalDate): RaskobkiLoad = withContext(Dispatchers.IO) {
        if (day < RaskobkiStart || day > raskobkiToday()) return@withContext RaskobkiLoad.OnlyOnSite
        val cached = prefs.getString(adapterPuzzleKey(day), null)
        val cachedPuzzle = cached?.let { decodeRelease(it, day) } ?: prefs.getString(puzzleKey(day), null)?.let {
            runCatching { parseRaskobkiPuzzle(json.parseToJsonElement(it).jsonObject) }.getOrNull()
        }?.takeIf { it.day == day }

        if (cachedPuzzle != null) {
            if (_config.value.mode == RaskobkiMode.WEBSITE) return@withContext RaskobkiLoad.WebsiteMode
            if (BuildConfig.DEBUG) Log.d(TAG, "release $day loaded from cache")
            return@withContext RaskobkiLoad.Ready(cachedPresentation(day)?.applyTo(cachedPuzzle) ?: cachedPuzzle)
        }
        if (refreshConfig().mode == RaskobkiMode.WEBSITE) return@withContext RaskobkiLoad.WebsiteMode
        if (networkMonitor.current().type == NetworkType.NONE) {
            return@withContext RaskobkiLoad.Failed
        }
        val data = runCatching { RaskobkiApi.release(day) }.getOrElse { error ->
            logAdapterFailure("release", error)
            if (_config.value.mode == RaskobkiMode.WEBSITE) return@withContext RaskobkiLoad.WebsiteMode
            return@withContext if (error is RaskobkiApiException && error.code == 404) {
                RaskobkiLoad.OnlyOnSite
            } else {
                RaskobkiLoad.Failed
            }
        }
        val puzzle = decodeRelease(data, day) ?: run {
            Log.w(TAG, "adapter release has an unsupported format")
            return@withContext RaskobkiLoad.OnlyOnSite
        }
        val latest = synchronized(this@RaskobkiRepository) {
            if (_config.value.mode == RaskobkiMode.WEBSITE) return@withContext RaskobkiLoad.WebsiteMode
            val latestData = prefs.getString(adapterPuzzleKey(day), null)
            val current = latestData?.let { decodeRelease(it, day) }
            if (latestData != cached && current != null && current.contentRevision > puzzle.contentRevision) current else {
                prefs.edit {
                    putString(adapterPuzzleKey(day), data)
                    putString(presentationKey(day), "")
                    remove(puzzleKey(day))
                }
                puzzle
            }
        }
        RaskobkiLoad.Ready(latest)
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
        downloaded ?: java.io.File(artDir, "${puzzle.day}.svg").takeIf { it.isFile && it.length() > 0 }
    }

    // ---- Прогресс ----

    @Synchronized
    internal fun save(session: Session, puzzle: RaskobkiPuzzle, state: RaskobkiState): Boolean {
        if (!current(session)) return false
        val previousState = local[puzzle.day]
        val merged = previousState?.let { mergeStates(it, state) } ?: state
        if (merged == previousState || merged == RaskobkiState()) return true
        local = local + (puzzle.day to merged)
        val uid = session.uid
        prefs.edit {
            putString(stateKey(puzzle.day), json.encodeToString(RaskobkiState.serializer(), merged))
            if (uid != null) {
                val key = pendingKey(uid, puzzle.puzzleId)
                val previous = readPending(key)
                val outgoing = merged.copy(x = emptyMap(), a = emptyList())
                val snapshot = PendingResult(
                    puzzle.day.toString(), puzzle.puzzleId, puzzle.artifactId,
                    puzzle.contentRevision, puzzle.scoringVersion,
                    previous?.let { mergeStates(it.state, outgoing) } ?: outgoing,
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
                val path = route.document(uid, day, pending.releaseId) ?: continue
                val merged = pushNow(session, uid, token, pending, route, path) ?: break
                synchronized(this@RaskobkiRepository) {
                    if (current(session) && activeProgressRoute() == route) {
                        if (readPending(key) == pending) prefs.edit { remove(key) }
                        _pendingReleases.value = pendingReleaseIds(uid)
                        mergeCloudState(day, merged)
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
        val streak = if (merged.c && merged.completedAt?.let {
                Instant.ofEpochMilli(it).atZone(RaskobkiZone).toLocalDate() == day
            } == true
        ) raskobkiStreak(_progress.value + (day to merged), day).size.toLong() else 0L
        val metadata = buildJsonObject {
            put("schemaVersion", 2)
            put("uid", uid)
            put("releaseId", pending.releaseId)
            put("slot", (existing["slot"] as? JsonPrimitive)?.longOrNull ?: 0)
            put("releaseKind", "daily")
            put("dayKey", day.toString())
            put("artifactId", existing.text("artifactId").ifBlank { pending.artifactId })
            put("contentRevision", maxOf(pending.contentRevision, existing.number("contentRevision")))
            put("scoringVersion", maxOf(pending.scoringVersion, existing.number("scoringVersion")))
            put("status", if (merged.c) "completed" else "in_progress")
            put("solvedNodeIds", strings(merged.s))
            put("hintedNodeIds", strings(merged.h))
            put("revealedNodeIds", strings(merged.rv))
            put("assistedNodeIds", strings((existing.stringList("assistedNodeIds") + merged.h + merged.rv).distinct()))
            put("peekHintCount", merged.h.size)
            put("revealHintCount", merged.rv.size)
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

    private fun readProgress(): Map<LocalDate, RaskobkiState> = parseSavedStates(prefs.all, STATE_PREFIX)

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
            _pendingReleases.value = pendingReleaseIds(signedIn.uid)
            syncedAt = 0L
            pendingKeys(signedIn.uid).mapNotNull(::readPending).forEach { pending ->
                mergeCloudState(LocalDate.parse(pending.day), pending.state)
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
        _pendingReleases.value = emptySet()
        _ready.value = true
        prefs.edit {
            prefs.all.keys.filter { it.startsWith(STATE_PREFIX) || it.startsWith(RESULT_PREFIX) }.forEach(::remove)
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
            RaskobkiApi.document("public_profiles/$uid", token)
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
        val cloud = runCatching { RaskobkiApi.collection("users_private/$uid", "progress", token) }
            .onFailure { logFailure("legacy progress", it) }.getOrDefault(emptyMap())
        val published = runCatching { RaskobkiApi.collection("public_results/$uid", "puzzles", token) }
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
            cloud.values.forEach { record ->
                val day = runCatching { LocalDate.parse(record.text("dayKey")) }.getOrNull() ?: return@forEach
                val state = parseCloudState(record["state"] as? JsonObject ?: return@forEach)
                if (day !in canonicalStates) mergeCloudState(day, state)
            }
            results = (legacyResults ?: results).filterKeys { it !in canonicalStates }
            saveResults(results)
            publish()
            syncedAt = SystemClock.elapsedRealtime()
            syncedRoute = route
        }
    }

    private fun playerResults(records: Map<String, JsonObject>): Map<LocalDate, RaskobkiState> =
        records.mapNotNull { (id, record) ->
            val day = runCatching { LocalDate.parse(record.text("dayKey")) }.getOrNull() ?: return@mapNotNull null
            if (id != "$day-q1" || record.text("releaseKind") != "daily") return@mapNotNull null
            day to parsePlayerResult(record)
        }.toMap()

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
            mergeCanonicalAnswers(session, puzzle.day, mapOf(node.id to answer))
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
                    mergeCanonicalAnswers(session, puzzle.day, restored)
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
    private fun mergeCanonicalAnswers(session: Session, day: LocalDate, answers: Map<String, String>) {
        if (!current(session)) return
        val state = local[day] ?: return
        val resolved = answers.filter { (id, answer) -> id in state.s && answer.isNotBlank() }
        if (resolved.isNotEmpty()) storeLocal(day, state.copy(x = state.x + resolved))
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Картинки выпусков — небольшие SVG; больше — что-то не то. */
    private val MAX_ART_BYTES = 512 * 1024

    private fun puzzleKey(day: LocalDate) = "$PUZZLE_PREFIX$day"
    private fun adapterPuzzleKey(day: LocalDate) = "adapter_puzzle_$day"
    private fun presentationKey(day: LocalDate) = "adapter_presentation_$day"
    private fun stateKey(day: LocalDate) = "$STATE_PREFIX$day"

    private companion object {
        const val TAG = "Raskobki"
        const val PREFS = "raskobki"
        const val PUZZLE_PREFIX = "puzzle_"
        const val STATE_PREFIX = "state_"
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
