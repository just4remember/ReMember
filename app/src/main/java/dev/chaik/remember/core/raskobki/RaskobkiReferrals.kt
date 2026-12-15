package dev.chaik.remember.core.raskobki

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.chaik.remember.BuildConfig
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class RaskobkiReferrals(
    private val prefs: SharedPreferences,
    private val active: (RaskobkiRepository.Session) -> Boolean,
    private val token: suspend (RaskobkiRepository.Session) -> String?,
) {
    private val lock = Mutex()
    private var status: Pair<RaskobkiRepository.Session, ReferralStatus>? = null

    suspend fun inviteLink(session: RaskobkiRepository.Session): String = withContext(Dispatchers.IO) {
        lock.withLock {
            val uid = checkNotNull(session.uid)
            val bearer = checkNotNull(token(session))
            check(active(session))
            val visitor = prefs.getString("referral_visitor", null) ?: UUID.randomUUID().toString().replace("-", "").also {
                prefs.edit { putString("referral_visitor", it) }
            }
            val response = RaskobkiApi.call(BuildConfig.RASKOBKI_REFERRALS_FUNCTION, buildJsonObject {
                put("action", "link")
                put("visitorKey", visitor)
                put("expectedUid", uid)
            }, bearer)
            check(active(session))
            val code = (response["token"] as? JsonPrimitive)?.content.orEmpty()
            check(Regex("[A-Za-z0-9_-]{24,64}").matches(code))
            BuildConfig.RASKOBKI_SITE_URL.trimEnd('/') + BuildConfig.RASKOBKI_REFERRAL_LINK_PREFIX + code
        }
    }

    fun record(uid: String, releaseId: String, completed: Boolean) {
        val key = "referral_results_$uid/$releaseId"
        prefs.edit { putBoolean(key, completed || prefs.getBoolean(key, false)) }
    }

    suspend fun flush(session: RaskobkiRepository.Session) = withContext(Dispatchers.IO) {
        val uid = session.uid ?: return@withContext
        val prefix = "referral_results_$uid/"
        lock.withLock {
            if (!active(session)) return@withLock
            val results = prefs.all.mapNotNull { (key, value) ->
                (value as? Boolean)?.takeIf { key.startsWith(prefix) }?.let { key to it }
            }
            if (results.isEmpty()) return@withLock
            try {
                val bearer = token(session) ?: return@withLock
                fun call(action: String, releaseId: String? = null) =
                    RaskobkiApi.call(BuildConfig.RASKOBKI_REFERRALS_FUNCTION, buildJsonObject {
                        put("action", action)
                        put("expectedUid", uid)
                        if (releaseId != null) put("releaseId", releaseId)
                    }, bearer)
                val now = System.currentTimeMillis()
                var current = status?.takeIf { it.first == session && now - it.second.checkedAt < 15 * 60_000L }?.second
                    ?: call("status").let {
                        ReferralStatus(
                            attributed = it["attributed"] == JsonPrimitive(true),
                            started = it["started"] == JsonPrimitive(true),
                            finished = it["finished"] == JsonPrimitive(true),
                            checkedAt = now,
                        )
                    }
                for ((key, completed) in results) {
                    if (!active(session)) return@withLock
                    if (current.attributed && !current.finished && (!current.started || completed)) {
                        val response = call("progress", key.removePrefix(prefix))
                        current = current.copy(
                            started = current.started || response["started"] == JsonPrimitive(true),
                            finished = response["finished"] == JsonPrimitive(true),
                        )
                        if (completed && !current.finished || !completed && !current.started) continue
                    }
                    if (active(session) && prefs.getBoolean(key, false) == completed) prefs.edit { remove(key) }
                }
                status = session to current
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Сохраняем подтверждённый результат для следующей попытки.
            }
        }
    }

    private data class ReferralStatus(
        val attributed: Boolean,
        val started: Boolean,
        val finished: Boolean,
        val checkedAt: Long,
    )
}
