package dev.chaik.remember.core.raskobki

import android.content.Context
import android.os.SystemClock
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

    /** Нет интернета или сервер не ответил. */
    data object Failed : RaskobkiLoad
}

data class RaskobkiAccount(val uid: String, val email: String, val name: String?)

/**
 * Ра[скобки]: выпуски, прогресс на телефоне и аккаунт сайта. Выпуск скачивается один раз и лежит
 * в кеше, данные аккаунта читаются не чаще раза в 5 минут — каждое чтение стоит автору игры денег.
 */
class RaskobkiRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Картинки выпусков: скачиваются один раз и дальше видны без сети. */
    private val artDir = java.io.File(context.filesDir, "raskobki-art")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var local = readProgress()
    private var results = parseSavedStates(prefs.all, RESULT_PREFIX)
    private val _progress = MutableStateFlow(mergeWithResults(results, local))
    private val _account = MutableStateFlow(readAccount())
    private val _ready = MutableStateFlow(_account.value == null || prefs.getBoolean(KEY_RESULTS_SAVED, false))

    /** Прогресс по дням вместе с результатами аккаунта. */
    val progress: StateFlow<Map<LocalDate, RaskobkiState>> = _progress
    val account: StateFlow<RaskobkiAccount?> = _account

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

    private val resultLock = Mutex()

    // ---- Выпуски ----

    suspend fun puzzle(day: LocalDate): RaskobkiLoad = withContext(Dispatchers.IO) {
        val cached = prefs.getString(puzzleKey(day), null)
        val cachedPuzzle = cached?.let {
            runCatching { parseRaskobkiPuzzle(json.parseToJsonElement(it).jsonObject) }.getOrNull()
        }?.takeIf { it.day == day }
        if (cachedPuzzle?.schemaVersion == PUBLIC_RELEASE_SCHEMA) {
            return@withContext RaskobkiLoad.Ready(cachedPuzzle)
        }
        val data = runCatching { RaskobkiApi.document("releases_public/$day-q1") }.getOrElse { error ->
            val closed = error is RaskobkiApiException && error.code in CLOSED_CODES
            return@withContext when {
                closed -> RaskobkiLoad.OnlyOnSite
                cachedPuzzle != null -> RaskobkiLoad.Ready(cachedPuzzle)
                else -> RaskobkiLoad.Failed
            }
        }
        val puzzle = parseRaskobkiPuzzle(data)?.takeIf { it.schemaVersion == PUBLIC_RELEASE_SCHEMA && it.day == day }
            ?: return@withContext RaskobkiLoad.OnlyOnSite
        prefs.edit { putString(puzzleKey(day), data.toString()) }
        RaskobkiLoad.Ready(puzzle)
    }

    /** Картинка выпуска (SVG-файл); null — у выпуска её нет или не скачалась. */
    suspend fun cardArt(puzzle: RaskobkiPuzzle): java.io.File? = withContext(Dispatchers.IO) {
        val url = puzzle.cardImage ?: return@withContext null
        val file = java.io.File(artDir, "${puzzle.day}.svg")
        if (file.exists() && file.length() > 0) return@withContext file
        runCatching {
            val bytes = RaskobkiApi.download(url, MAX_ART_BYTES)
            // Ждём именно SVG: что-то другое показывать не будем
            if (!String(bytes, 0, minOf(bytes.size, 512)).contains("<svg")) return@runCatching null
            artDir.mkdirs()
            val temp = java.io.File(artDir, "${puzzle.day}.tmp")
            temp.writeBytes(bytes)
            if (temp.renameTo(file)) file else null
        }.getOrNull()
    }

    // ---- Прогресс ----

    fun save(day: LocalDate, state: RaskobkiState) {
        local = local + (day to state)
        publish()
        prefs.edit { putString(stateKey(day), json.encodeToString(RaskobkiState.serializer(), state)) }
    }

    /** Отправить прогресс выпуска в аккаунт. */
    fun push(puzzle: RaskobkiPuzzle) {
        if (_account.value == null) return
        scope.launch { runCatching { pushNow(puzzle) }.onFailure { logFailure("save result", it) } }
    }

    /** Сохранить результат в той же коллекции, что и сайт. */
    fun complete(puzzle: RaskobkiPuzzle) = push(puzzle)

    private fun publish() {
        _progress.value = mergeWithResults(results, local)
    }

    private suspend fun pushNow(puzzle: RaskobkiPuzzle) = resultLock.withLock {
        val account = _account.value ?: return@withLock
        val token = idToken() ?: return@withLock
        val path = "players/${account.uid}/results/${puzzle.puzzleId}"
        repeat(MAX_WRITE_ATTEMPTS) { attempt ->
            val snapshot = try {
                RaskobkiApi.readDocument(path, token)
            } catch (error: RaskobkiApiException) {
                if (error.code == 404) null else throw error
            }
            val existing = firestoreFields(snapshot?.get("fields") as? JsonObject)
            val state = local[puzzle.day] ?: return@withLock
            val merged = if (snapshot == null) state else mergeStates(state, parsePlayerResult(existing))
            val fields = playerResultFields(account.uid, puzzle, merged, state, existing)
            val currentFields = snapshot?.get("fields") as? JsonObject
            if (currentFields.orEmpty().filterKeys { it != "updatedAt" } != fields) {
                val updateTime = (snapshot?.get("updateTime") as? JsonPrimitive)?.contentOrNull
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
            if (_account.value?.uid == account.uid) mergeCloudState(puzzle.day, merged)
            return@withLock
        }
    }

    private fun playerResultFields(
        uid: String,
        puzzle: RaskobkiPuzzle,
        merged: RaskobkiState,
        localState: RaskobkiState,
        existing: JsonObject,
    ): JsonObject {
        val streak = if (merged.c && merged.completedAt?.let {
                Instant.ofEpochMilli(it).atZone(RaskobkiZone).toLocalDate() == puzzle.day
            } == true
        ) raskobkiStreak(_progress.value + (puzzle.day to merged), puzzle.day).size.toLong() else 0L
        val metadata = buildJsonObject {
            put("schemaVersion", 2)
            put("uid", uid)
            put("releaseId", puzzle.puzzleId)
            put("slot", (existing["slot"] as? JsonPrimitive)?.longOrNull ?: 0)
            put("releaseKind", "daily")
            put("dayKey", puzzle.day.toString())
            put("artifactId", existing.text("artifactId").ifBlank { puzzle.artifactId })
            put("contentRevision", maxOf(puzzle.contentRevision, existing.number("contentRevision")))
            put("scoringVersion", maxOf(puzzle.scoringVersion, existing.number("scoringVersion")))
            put("status", if (merged.c) "completed" else "in_progress")
            put("solvedNodeIds", strings(merged.s))
            put("hintedNodeIds", strings(merged.h))
            put("revealedNodeIds", strings(merged.rv))
            put("assistedNodeIds", strings((existing.stringList("assistedNodeIds") + merged.h + merged.rv).distinct()))
            put("peekHintCount", merged.h.size)
            put("revealHintCount", merged.rv.size)
            put("events", existing["events"] as? JsonArray ?: JsonArray(emptyList()))
            put("score", maxOf(existing.number("score"), if (localState.c) localState.score.toLong() else 0L))
            put("wrongAttempts", merged.w)
            put("elapsedMs", maxOf(existing.number("elapsedMs"), merged.e * 1000))
            put("streakLength", maxOf(existing.number("streakLength"), streak))
            put("visibility", if (existing.text("visibility") == "private") "private" else "public")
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
        if (merged != current) save(day, merged)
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
        val signedIn = RaskobkiApi.signIn(email, oobCode)
        store(signedIn)
        pendingEmail = null
        prefs.edit {
            putString(KEY_UID, signedIn.uid)
            putString(KEY_EMAIL, email)
        }
        _account.value = RaskobkiAccount(signedIn.uid, email, null)
        syncedAt = 0L
        _ready.value = false
        runCatching { sync() }
    }

    fun signOut() {
        tokens = null
        syncedAt = 0L
        local = emptyMap()
        results = emptyMap()
        publish()
        _account.value = null
        _ready.value = true
        prefs.edit {
            prefs.all.keys.filter { it.startsWith(STATE_PREFIX) || it.startsWith(RESULT_PREFIX) }.forEach(::remove)
            remove(KEY_RESULTS_SAVED)
            remove(KEY_UID)
            remove(KEY_EMAIL)
            remove(KEY_NAME)
            remove(KEY_TOKEN)
        }
    }

    /** Подтянуть данные аккаунта, но не чаще раза в [SYNC_INTERVAL_MS]: каждое чтение платное. */
    suspend fun sync() = withContext(Dispatchers.IO) {
        // Даже если сервер не ответил, ждать больше нечего: показываем что есть
        try {
            syncNow()
        } finally {
            _ready.value = true
        }
    }

    private suspend fun syncNow() {
        val account = _account.value ?: return
        if (SystemClock.elapsedRealtime() - syncedAt < SYNC_INTERVAL_MS && syncedAt != 0L) return
        val token = idToken() ?: return
        val name = runCatching {
            (RaskobkiApi.document("public_profiles/${account.uid}", token)["displayName"] as? JsonPrimitive)?.contentOrNull
        }.getOrNull()
        if (name != null) {
            prefs.edit { putString(KEY_NAME, name) }
            _account.value = account.copy(name = name)
        }
        val canonical = runCatching { RaskobkiApi.collection("players/${account.uid}", "results", token) }
            .onFailure { logFailure("player results", it) }.getOrThrow()
        val canonicalDays = canonical.mapNotNull { (id, record) ->
            val day = runCatching { LocalDate.parse(record.text("dayKey")) }.getOrNull() ?: return@mapNotNull null
            if (id != "$day-q1" || record.text("releaseKind") != "daily") return@mapNotNull null
            mergeCloudState(day, parsePlayerResult(record))
            day
        }.toSet()
        val cloud = runCatching { RaskobkiApi.collection("users_private/${account.uid}", "progress", token) }
            .onFailure { logFailure("legacy progress", it) }.getOrDefault(emptyMap())
        cloud.values.forEach { record ->
            val day = runCatching { LocalDate.parse((record["dayKey"] as? JsonPrimitive)?.contentOrNull) }.getOrNull() ?: return@forEach
            val state = parseCloudState(record["state"] as? JsonObject ?: return@forEach)
            if (day !in canonicalDays) mergeCloudState(day, state)
        }
        val published = runCatching { RaskobkiApi.collection("public_results/${account.uid}", "puzzles", token) }
            .onFailure { logFailure("legacy results", it) }.getOrNull()
        results = (published?.mapNotNull { (id, result) ->
            val day = runCatching { LocalDate.parse(id.take(DATE_LENGTH)) }.getOrNull() ?: return@mapNotNull null
            day to RaskobkiState(
                h = result.stringList("peekHintNodeIds"),
                rv = result.stringList("revealHintNodeIds"),
                w = result.number("wrongAttempts").toInt(),
                e = result.number("elapsedSeconds"),
                completedAt = millis(result["completedAt"]),
                c = true,
            )
        }?.toMap() ?: results).filterKeys { it !in canonicalDays }
        saveResults(results)
        publish()
        syncedAt = SystemClock.elapsedRealtime()
    }

    /** В журнал идут только код и текст ошибки сервера. */
    private fun logFailure(what: String, error: Throwable) {
        val code = (error as? RaskobkiApiException)?.code
        Log.w(TAG, "sync $what failed: $code ${error.javaClass.simpleName} ${error.message}")
    }

    private fun readAccount(): RaskobkiAccount? {
        val uid = prefs.getString(KEY_UID, null) ?: return null
        return RaskobkiAccount(uid, prefs.getString(KEY_EMAIL, null).orEmpty(), prefs.getString(KEY_NAME, null))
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

    private suspend fun idToken(): String? = tokenLock.withLock {
        tokens?.takeIf { it.expiresAt > System.currentTimeMillis() + TOKEN_MARGIN_MS }?.let { return it.idToken }
        val refresh = tokens?.refreshToken ?: readRefreshToken() ?: return null
        val fresh = try {
            RaskobkiApi.refresh(refresh)
        } catch (error: RaskobkiApiException) {
            // Вход отозван — нужно войти заново; прогресс на телефоне остаётся
            if (error.code == 400) {
                _account.value = null
                tokens = null
                prefs.edit {
                    remove(KEY_UID)
                    remove(KEY_TOKEN)
                }
            }
            return null
        } catch (_: Exception) {
            return null
        }
        store(fresh)
        fresh.idToken
    }

    private fun store(value: RaskobkiTokens) {
        tokens = value
        prefs.edit { putString(KEY_TOKEN, encrypt(value.refreshToken)) }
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
    fun answerAccepted(puzzle: RaskobkiPuzzle, node: RaskobkiNode, raw: String) {
        val hash = sha256(normalizeAnswer(raw, PUBLIC_RELEASE_SCHEMA))
        if (puzzle.schemaVersion == PUBLIC_RELEASE_SCHEMA && hash == node.hashes.firstOrNull()) return
        scope.launch {
            val answer = canonicalAnswer(buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("nodeId", node.id)
                put("purpose", "alias")
                put("matchedHash", hash)
            }) ?: return@launch
            mergeCanonicalAnswers(puzzle.day, mapOf(node.id to answer))
        }
    }

    suspend fun reveal(puzzle: RaskobkiPuzzle, nodeId: String, solved: List<String>): String? =
        withContext(Dispatchers.IO) {
            canonicalAnswer(buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("nodeId", nodeId)
                put("purpose", "hint")
                put("solvedNodeIds", strings(solved.distinct().take(256)))
            })
        }

    fun restoreSolvedAnswers(puzzle: RaskobkiPuzzle, solved: List<String>, answers: Map<String, String>) {
        if (_account.value == null) return
        val missing = solved.filter { answers[it].isNullOrBlank() }.distinct().take(256)
        if (missing.isEmpty()) return
        scope.launch {
            val token = idToken() ?: return@launch
            val data = buildJsonObject {
                put("releaseId", puzzle.puzzleId)
                put("purpose", "solved")
                put("nodeIds", strings(missing))
            }
            runCatching { RaskobkiApi.call("getCanonicalReleaseAnswer", data, token) }
                .onFailure { logFailure("restore answers", it) }.getOrNull()
                ?.let { response ->
                    val restored = (response["answers"] as? JsonObject).orEmpty().filterKeys { it in missing }
                        .mapValues { (_, value) -> (value as? JsonPrimitive)?.contentOrNull.orEmpty() }
                    mergeCanonicalAnswers(puzzle.day, restored)
                }
        }
    }

    private suspend fun canonicalAnswer(data: JsonObject): String? =
        runCatching { RaskobkiApi.call("getCanonicalReleaseAnswer", data, idToken()).text("answer") }
            .onFailure { logFailure("canonical answer", it) }.getOrNull()?.takeIf { it.isNotBlank() }

    @Synchronized
    private fun mergeCanonicalAnswers(day: LocalDate, answers: Map<String, String>) {
        val state = local[day] ?: return
        val resolved = answers.filter { (id, answer) -> id in state.s && answer.isNotBlank() }
        if (resolved.isNotEmpty()) save(day, state.copy(x = state.x + resolved))
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Картинки выпусков — небольшие SVG; больше — что-то не то. */
    private val MAX_ART_BYTES = 512 * 1024

    private fun puzzleKey(day: LocalDate) = "$PUZZLE_PREFIX$day"
    private fun stateKey(day: LocalDate) = "$STATE_PREFIX$day"

    private companion object {
        const val TAG = "Raskobki"
        const val PREFS = "raskobki"
        const val PUZZLE_PREFIX = "puzzle_"
        const val STATE_PREFIX = "state_"
        const val RESULT_PREFIX = "result_"
        const val KEY_RESULTS_SAVED = "results_saved"
        const val KEY_PENDING = "pending_email"
        const val KEY_UID = "uid"
        const val KEY_EMAIL = "email"
        const val KEY_NAME = "name"
        const val KEY_TOKEN = "refresh_token"
        const val KEY_BRACKET_COLOR = "bracket_color"
        const val KEY_ANSWER_COLOR = "answer_color"
        const val DATE_LENGTH = 10
        const val SYNC_INTERVAL_MS = 5 * 60_000L
        const val MAX_WRITE_ATTEMPTS = 3
        val WRITE_CONFLICTS = setOf("ABORTED", "FAILED_PRECONDITION", "ALREADY_EXISTS")
        const val TOKEN_MARGIN_MS = 60_000L
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "remember_raskobki_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val CLOSED_CODES = setOf(403, 404)
        val json = Json { ignoreUnknownKeys = true }
    }
}
