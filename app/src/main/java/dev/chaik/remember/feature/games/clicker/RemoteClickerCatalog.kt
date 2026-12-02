package dev.chaik.remember.feature.games.clicker

import android.content.Context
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

internal class RemoteClickerCatalog(context: Context) {
    private val cache = AtomicFile(File(context.noBackupFilesDir, "cosmo-catalog.json"))
    private val refreshLock = Mutex()

    @Serializable
    private data class Snapshot(val url: String, val etag: String?, val body: String)

    suspend fun cached(): ClickerCatalog? = withContext(Dispatchers.IO) {
        readSnapshot()?.second
    }

    suspend fun refresh(): ClickerCatalog? = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            try {
                fetch()
            } catch (e: IOException) {
                Log.d("CosmoCatalog", "Не удалось обновить каталог", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.w("CosmoCatalog", "Некорректный каталог", e)
                null
            }
        }
    }

    private fun fetch(): ClickerCatalog? {
        val saved = readSnapshot()
        val connection = URI(CATALOG_URL).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            saved?.first?.etag?.let { connection.setRequestProperty("If-None-Match", it) }
            return when (connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> saved?.second
                HttpURLConnection.HTTP_OK -> {
                    val bytes = connection.inputStream.use { it.readNBytes(MAX_CATALOG_BYTES + 1) }
                    require(bytes.size <= MAX_CATALOG_BYTES) { "Каталог превышает допустимый размер" }
                    val body = bytes.toString(Charsets.UTF_8)
                    val catalog = parse(body)
                    val snapshot = Snapshot(CATALOG_URL, connection.getHeaderField("ETag"), body)
                    synchronized(cache) {
                        val output = cache.startWrite()
                        try {
                            output.write(Json.encodeToString(snapshot).toByteArray(Charsets.UTF_8))
                            cache.finishWrite(output)
                        } catch (e: IOException) {
                            cache.failWrite(output)
                            throw e
                        }
                    }
                    catalog
                }
                else -> throw IOException("HTTP ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun readSnapshot(): Pair<Snapshot, ClickerCatalog>? = try {
        val bytes = synchronized(cache) { cache.readFully() }
        val snapshot = Json.decodeFromString<Snapshot>(bytes.toString(Charsets.UTF_8))
        if (snapshot.url == CATALOG_URL) snapshot to parse(snapshot.body) else null
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parse(body: String): ClickerCatalog = ClickerCatalog.parse(body).also { catalog ->
        require(catalog.version > 0 && catalog.rules.levels.isNotEmpty())
        val categories = catalog.categories.map { it.id }.toSet()
        require(categories.size == catalog.categories.size && catalog.categories.any { !it.hidden && !it.temporary })
        require(catalog.cardsById.size == catalog.cards.size)
        require(catalog.cards.all { card ->
            card.category in categories && card.requires.all { it.card in catalog.cardsById }
        })
    }

    companion object {
        private val baseUrl = BuildConfig.COSMO_BASE_URL.trimEnd('/')
        private val CATALOG_URL = "$baseUrl/api/cosmo/cards"
        private const val MAX_CATALOG_BYTES = 1024 * 1024
        private val imageName = Regex("""uploads/[a-f0-9]{64}\.(png|jpg|webp)""")

        fun imageUrl(name: String?): String? =
            name?.takeIf(imageName::matches)?.let { "$baseUrl/api/cosmo/images/$it" }
    }
}
