package dev.chaik.remember.feature.games.clicker

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.feature.games.clicker.engine.ClickerCatalog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class ClickerCatalogRefresh(val catalog: ClickerCatalog?, val delayMillis: Long)

internal class RemoteClickerCatalog(context: Context) {
    private val cache = AtomicFile(File(context.noBackupFilesDir, "cosmo-catalog.json"))
    private val refreshPreferences = context.getSharedPreferences("cosmo-catalog-refresh", Context.MODE_PRIVATE)
    private val refreshLock = Mutex()
    private var nextRefreshAt: Long? = null

    @Serializable
    private data class Snapshot(val url: String, val etag: String?, val body: String, val sha256: String? = null)

    private data class Response(val status: Int, val etag: String?, val body: String?)

    suspend fun cached(): ClickerCatalog? = withContext(Dispatchers.IO) {
        readSnapshot()?.second
    }

    suspend fun refresh(): ClickerCatalogRefresh = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val saved = readSnapshot()
            val now = SystemClock.elapsedRealtime()
            val deadline = nextRefreshAt ?: run {
                val lastAttempt = refreshPreferences.getLong(LAST_ATTEMPT, 0)
                val elapsed = (System.currentTimeMillis() - lastAttempt).coerceAtLeast(0)
                (now + (REFRESH_INTERVAL_MS - elapsed).coerceAtLeast(0)).also { nextRefreshAt = it }
            }
            if (now < deadline) return@withLock ClickerCatalogRefresh(saved?.second, deadline - now)

            nextRefreshAt = now + REFRESH_INTERVAL_MS
            refreshPreferences.edit().putLong(LAST_ATTEMPT, System.currentTimeMillis()).apply()
            val catalog = try {
                fetch(saved)
            } catch (e: IOException) {
                Log.d("CosmoCatalog", "Не удалось обновить каталог", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.w("CosmoCatalog", "Некорректный каталог", e)
                null
            }
            ClickerCatalogRefresh(catalog, (now + REFRESH_INTERVAL_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }

    private fun fetch(saved: Pair<Snapshot, ClickerCatalog>?): ClickerCatalog {
        val base = saved?.first?.sha256?.let { ClickerCatalogSyncBase(saved.first.body, saved.second.version, it) }
        val url = base?.let { "$SYNC_URL?fromVersion=${it.version}&fromSha256=${it.sha256}" } ?: SYNC_URL
        val response = request(url, saved?.first?.etag?.takeIf { base != null }, MAX_SYNC_BYTES)
        if (response.status in LEGACY_SYNC_STATUSES) return fetchLegacy(saved)
        if (response.status == HttpURLConnection.HTTP_NOT_MODIFIED && base != null) return checkNotNull(saved).second

        val update = try {
            decodeClickerCatalogSync(response.requireBody(), base)
        } catch (e: IllegalArgumentException) {
            if (base == null) throw e
            Log.w("CosmoCatalog", "Не удалось применить обновление, загружаем полный каталог", e)
            val full = request(SYNC_URL, null, MAX_SYNC_BYTES)
            return saveSync(full, decodeClickerCatalogSync(full.requireBody(), null))
        }
        return saveSync(response, update)
    }

    private fun saveSync(response: Response, update: ClickerCatalogUpdate): ClickerCatalog {
        writeSnapshot(Snapshot(CATALOG_URL, response.etag, update.body, update.sha256))
        return update.catalog
    }

    private fun fetchLegacy(saved: Pair<Snapshot, ClickerCatalog>?): ClickerCatalog {
        val legacyETag = saved?.first?.takeIf { it.sha256 == null }?.etag
        val response = request(CATALOG_URL, legacyETag, MAX_COSMO_CATALOG_BYTES)
        if (response.status == HttpURLConnection.HTTP_NOT_MODIFIED && legacyETag != null) return checkNotNull(saved).second
        val body = response.requireBody()
        val catalog = parseRemoteClickerCatalog(body)
        writeSnapshot(Snapshot(CATALOG_URL, response.etag, body))
        return catalog
    }

    private fun Response.requireBody(): String = body ?: throw IOException("HTTP $status")

    private fun request(url: String, etag: String?, maxBytes: Int): Response {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            etag?.let { connection.setRequestProperty("If-None-Match", it) }
            val status = connection.responseCode
            val body = if (status == HttpURLConnection.HTTP_OK) {
                val bytes = connection.inputStream.use { it.readNBytes(maxBytes + 1) }
                require(bytes.size <= maxBytes) { "Ответ каталога превышает допустимый размер" }
                bytes.toString(Charsets.UTF_8)
            } else null
            return Response(status, connection.getHeaderField("ETag"), body)
        } finally {
            connection.disconnect()
        }
    }

    private fun writeSnapshot(snapshot: Snapshot) {
        val bytes = Json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)
        synchronized(cache) {
            val output = cache.startWrite()
            try {
                output.write(bytes)
                cache.finishWrite(output)
            } catch (e: IOException) {
                cache.failWrite(output)
                throw e
            }
        }
    }

    private fun readSnapshot(): Pair<Snapshot, ClickerCatalog>? = try {
        val bytes = synchronized(cache) { cache.readFully() }
        val snapshot = Json.decodeFromString<Snapshot>(bytes.toString(Charsets.UTF_8))
        if (snapshot.url == CATALOG_URL) snapshot to parseRemoteClickerCatalog(snapshot.body) else null
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        private val baseUrl = BuildConfig.COSMO_BASE_URL.trimEnd('/')
        private val CATALOG_URL = "$baseUrl/api/cosmo/cards"
        private val SYNC_URL = "$CATALOG_URL/sync"
        private const val MAX_SYNC_BYTES = MAX_COSMO_CATALOG_BYTES + 4096
        private const val REFRESH_INTERVAL_MS = 5 * 60_000L
        private const val LAST_ATTEMPT = "lastAttemptMillis"
        private val LEGACY_SYNC_STATUSES = setOf(404, 405, 501)
        private val imageName = Regex("""uploads/[a-f0-9]{64}\.(png|jpg|webp)""")

        fun imageUrl(name: String?): String? =
            name?.takeIf(imageName::matches)?.let { "$baseUrl/api/cosmo/images/$it" }
    }
}
