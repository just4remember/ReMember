package dev.chaik.remember.core.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import dev.chaik.remember.core.database.DatabaseFactory
import dev.chaik.remember.core.database.ReMemberDatabase
import dev.chaik.remember.core.security.DatabaseKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Сколько места занимают данные приложения. */
data class StorageUsage(
    val databaseBytes: Long,
    val photoBytes: Long,
    val photoCount: Int,
    /** Видео: ролики вместе с их кадрами-обложками. */
    val videoBytes: Long = 0,
    val videoCount: Int = 0,
    /** Скачанные города и то, что карта запомнила сама. */
    val mapBytes: Long = 0,
) {
    /** Всё, что занимают данные; само приложение (код и ресурсы) не считаем. */
    val totalBytes: Long get() = databaseBytes + photoBytes + videoBytes + mapBytes
}

/** Проверенная копия, готовая заменить данные: когда сделана и сколько в ней фото. */
data class RestorePreview(val createdAt: Instant, val photoCount: Int)

/** Копия от более новой версии приложения — её база здесь не откроется. */
class NewerBackupException : IOException("Копия из более новой версии приложения")

/** Описание копии внутри архива. */
@Serializable
private data class BackupManifest(
    val format: Int,
    val createdAt: String,
    val databaseVersion: Int,
    val photos: Int,
)

/**
 * Резервная копия: база, ключ базы, фото и настройки ([BackupSettings]) — одним файлом,
 * зашифрованным паролем копии.
 *
 * Сама база зашифрована ключом из чипа этого телефона, поэтому в копию кладётся и её ключ
 * (под паролем). При восстановлении ключ перешифровывается ключом чипа нового телефона.
 *
 * Восстановление идёт в два шага: [prepareRestore] распаковывает и проверяет копию рядом
 * с данными, а подмена — [applyPendingRestore] — при следующем запуске, до открытия базы.
 * Так подмена не пересекается с работающим приложением, а оборванная — доделается
 * при следующем запуске.
 */
class BackupManager(
    private val context: Context,
    private val database: () -> ReMemberDatabase,
    private val keyManager: DatabaseKeyManager,
    // Ниже — только для тестов, чтобы не трогать настоящие данные
    private val databaseName: String = DatabaseFactory.DATABASE_NAME,
    private val filesRoot: File = context.filesDir,
    private val stagingRoot: File = context.noBackupFilesDir,
    /** Настройки — общие для процесса; тесты на телефоне не должны трогать настоящие. */
    private val withSettings: Boolean = true,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val photosDir get() = File(filesRoot, PHOTOS_DIR)
    private val dbFile get() = context.getDatabasePath(databaseName)
    private val staging get() = File(stagingRoot, STAGING_DIR)

    suspend fun usage(): StorageUsage = withContext(Dispatchers.IO) {
        val dbBytes = listOf("", "-wal", "-shm").sumOf { File(dbFile.path + it).takeIf(File::exists)?.length() ?: 0L }
        // У видео рядом с роликом <id>.mp4 лежат кадр-обложка <id>.webp и его миниатюра —
        // всё это считаем видео, остальное в папке — фото
        val files = photosDir.walkTopDown().filter { it.isFile }.toList()
        val videoIds = files.filter { it.parentFile == photosDir && it.extension == "mp4" }.map { it.nameWithoutExtension }.toSet()
        val (videoFiles, photoFiles) = files.partition { it.nameWithoutExtension in videoIds }
        val photoCount = photoFiles.count { it.parentFile == photosDir && it.extension == "webp" }
        // База карт MapLibre лежит рядом с фото; в копию она не входит
        val mapBytes = listOf("", "-wal", "-shm", "-journal").sumOf { File(filesRoot, MAP_DATABASE + it).takeIf(File::exists)?.length() ?: 0L }
        StorageUsage(
            databaseBytes = dbBytes,
            photoBytes = photoFiles.sumOf { it.length() },
            photoCount = photoCount,
            videoBytes = videoFiles.sumOf { it.length() },
            videoCount = videoIds.size,
            mapBytes = mapBytes,
        )
    }

    /**
     * Записать копию в [target] (файл, выбранный пользователем). Возвращает размер файла.
     * [onProgress] — доля записанного от 0 до 1: по байтам базы и фото, остальное мелочь.
     */
    suspend fun export(target: Uri, password: CharArray, onProgress: (Float) -> Unit = {}): Long = withContext(Dispatchers.IO) {
        val db = database().openHelper.writableDatabase
        // Всё из журнала WAL — в основной файл, чтобы копировать один файл
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        val photos = photosDir.walkTopDown().filter { it.isFile }.toList()
        val manifest = BackupManifest(
            format = FORMAT,
            createdAt = Instant.now().toString(),
            databaseVersion = db.version,
            photos = photos.count { it.parentFile == photosDir && it.extension == "webp" },
        )
        val wal = File(dbFile.path + "-wal")
        val progress = Progress(
            total = dbFile.length() + (if (wal.exists()) wal.length() else 0L) + photos.sumOf { it.length() },
            report = onProgress,
        )
        onProgress(0f)
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw FileNotFoundException(target.toString())
        output.use { raw ->
            ZipOutputStream(BackupCrypto.encrypt(BufferedOutputStream(raw), password)).use { zip ->
                // База зашифрована, фото — webp: сжимать бесполезно, только тратить время
                zip.setLevel(Deflater.NO_COMPRESSION)
                zip.putBytes(MANIFEST, json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
                zip.putBytes(KEY, keyManager.passphrase())
                // Настройки, будильники, игры, язык — всё, что не в базе
                if (withSettings) zip.putBytes(SETTINGS, BackupSettings.export(context).toByteArray())
                // Пока копируем файл базы, никто не пишет — снимок цельный
                db.beginTransaction()
                try {
                    zip.putFile(ARCHIVE_DB, dbFile, progress)
                    wal.takeIf { it.exists() && it.length() > 0 }?.let { zip.putFile(ARCHIVE_WAL, it, progress) }
                } finally {
                    db.endTransaction()
                }
                photos.forEach { zip.putFile("$PHOTOS_DIR/" + it.relativeTo(photosDir).invariantSeparatorsPath, it, progress) }
            }
        }
        onProgress(1f)
        context.contentResolver.openFileDescriptor(target, "r")?.use { it.statSize } ?: -1L
    }

    /**
     * Расшифровать и проверить копию [source]; если всё в порядке — она ждёт подмены при перезапуске
     * (см. [markRestoreReady]). Неверный пароль — [WrongPasswordException].
     */
    suspend fun prepareRestore(source: Uri, password: CharArray): RestorePreview = withContext(Dispatchers.IO) {
        val dir = staging.apply { deleteRecursively(); mkdirs() }
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw FileNotFoundException(source.toString())
            input.use { raw -> unpack(BackupCrypto.decrypt(BufferedInputStream(raw), password), dir) }

            val manifest = File(dir, MANIFEST).takeIf { it.exists() }
                ?.let { json.decodeFromString(BackupManifest.serializer(), it.readText()) }
                ?: throw NotBackupException()
            if (manifest.format != FORMAT) throw NotBackupException()
            if (manifest.databaseVersion > database().openHelper.readableDatabase.version) throw NewerBackupException()
            if (File(dir, KEY).length() != KEY_SIZE || !File(dir, ARCHIVE_DB).exists()) throw NotBackupException()
            RestorePreview(Instant.parse(manifest.createdAt), manifest.photos)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Подтверждено: при следующем запуске данные заменятся копией. */
    fun markRestoreReady() {
        File(staging, READY).createNewFile()
    }

    fun cancelRestore() {
        staging.deleteRecursively()
    }

    /**
     * Подменить данные копией, если она ждёт. Вызывать при запуске, до первого обращения к базе.
     * Каждый шаг можно повторить: оборвался посередине — доделается при следующем запуске.
     */
    fun applyPendingRestore() {
        val dir = staging
        if (!File(dir, READY).exists()) {
            if (dir.exists()) dir.deleteRecursively() // недопроверенная копия — не нужна
            return
        }
        Log.i(TAG, "Восстанавливаю данные из резервной копии")
        // Ключ базы — под чип этого телефона
        keyManager.replace(File(dir, KEY).readBytes())

        // База: новый файл встаёт на место старого одним переименованием
        File(dbFile.parentFile, dbFile.name + "-shm").delete()
        File(dbFile.parentFile, dbFile.name + "-journal").delete()
        val stagedDb = File(dir, ARCHIVE_DB)
        if (stagedDb.exists()) {
            dbFile.parentFile?.mkdirs()
            val wal = File(dbFile.path + "-wal")
            wal.delete()
            File(dir, ARCHIVE_WAL).takeIf { it.exists() }?.renameTo(wal)
            check(stagedDb.renameTo(dbFile)) { "Не удалось заменить базу" }
        }

        // Фото: старую папку — в сторону, новую — на место, старую — удалить
        val stagedPhotos = File(dir, PHOTOS_DIR)
        val old = File(filesRoot, "$PHOTOS_DIR.old")
        if (stagedPhotos.exists()) {
            old.deleteRecursively()
            photosDir.renameTo(old)
            check(stagedPhotos.renameTo(photosDir)) { "Не удалось заменить фото" }
        }
        old.deleteRecursively()

        // Настройки — до того, как их прочитает приложение. В старых копиях их нет: свои остаются
        File(dir, SETTINGS).takeIf { withSettings && it.exists() }?.let { file ->
            runCatching { BackupSettings.restore(context, file.readText()) }
                .onFailure { Log.w(TAG, "Не удалось вернуть настройки из копии", it) }
        }
        BackupSettings.resetRaskobkiSession(context)
        // При запуске скажем, что в копию не входит: адрес и пароль копий на сервер, PIN, вход в игру
        if (withSettings) RestoreNotice.mark(context)
        dir.deleteRecursively()
    }

    /** Распаковать архив в [dir], не выпуская файлы за её пределы. */
    private fun unpack(input: InputStream, dir: File) {
        val root = dir.canonicalFile
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val target = File(root, entry.name).canonicalFile
                // Имя вроде «../../что-то» вывело бы файл за пределы папки — такой архив не наш
                if (!target.path.startsWith(root.path + File.separator)) throw NotBackupException()
                val allowed = entry.name == MANIFEST || entry.name == KEY || entry.name == SETTINGS ||
                    entry.name.startsWith("$DB_DIR/") || entry.name.startsWith("$PHOTOS_DIR/")
                if (!allowed) continue
                target.parentFile?.mkdirs()
                target.outputStream().use { zip.copyTo(it) }
            }
        }
    }

    private fun ZipOutputStream.putBytes(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }

    private fun ZipOutputStream.putFile(name: String, file: File, progress: Progress? = null) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 8)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                write(buffer, 0, read)
                progress?.add(read)
            }
        }
        closeEntry()
    }

    /** Сколько записано из [total]; сообщает долю, только когда она меняется на процент. */
    private class Progress(private val total: Long, private val report: (Float) -> Unit) {
        private var done = 0L
        private var lastPercent = -1

        fun add(bytes: Int) {
            done += bytes
            val percent = if (total <= 0) 100 else (done * 100 / total).toInt().coerceAtMost(100)
            if (percent != lastPercent) {
                lastPercent = percent
                report(percent / 100f)
            }
        }
    }

    companion object {
        /** Расширение файла копии. */
        const val EXTENSION = "rmbak"
        private const val TAG = "Backup"
        private const val FORMAT = 1
        private const val MANIFEST = "manifest.json"
        private const val KEY = "key.bin"
        private const val KEY_SIZE = 32L
        private const val SETTINGS = "settings.json"
        private const val DB_DIR = "db"

        /** В архиве база всегда под одним именем — независимо от имени файла на телефоне. */
        private const val ARCHIVE_DB = "$DB_DIR/database.db"
        private const val ARCHIVE_WAL = "$DB_DIR/database.db-wal"
        private const val PHOTOS_DIR = "photos"

        /** Файл базы MapLibre (см. OfflineMaps). */
        private const val MAP_DATABASE = "mbgl-offline.db"
        private const val STAGING_DIR = "restore"
        private const val READY = "READY"
    }
}
