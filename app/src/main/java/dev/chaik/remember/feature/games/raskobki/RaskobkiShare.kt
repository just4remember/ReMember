package dev.chaik.remember.feature.games.raskobki

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.chaik.remember.BuildConfig
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiPuzzle
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import dev.chaik.remember.core.raskobki.RaskobkiState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SHARE_UID = "raskobki.share.uid"
private const val SHARE_RELEASE = "raskobki.share.release"

internal suspend fun shareRaskobkiResult(
    context: Context,
    session: RaskobkiRepository.Session,
    puzzle: RaskobkiPuzzle,
    state: RaskobkiState,
) {
    val title = context.getString(R.string.game_raskobki)
    val score = context.getString(R.string.raskobki_share_score, state.score)
    val url = when {
        puzzle.puzzleId == "${puzzle.day}-q1" ->
            "${BuildConfig.RASKOBKI_SITE_URL}/${BuildConfig.RASKOBKI_PLAY_PATH}/${puzzle.day}"
        puzzle.puzzleId in context.appContainer.raskobki.catalog.value.partners ->
            "${BuildConfig.RASKOBKI_SITE_URL}/${puzzle.puzzleId}"
        else -> BuildConfig.RASKOBKI_SITE_URL
    }
    val image = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "raskobki-shares").apply { mkdirs() }
        val expireBefore = System.currentTimeMillis() - 24 * 60 * 60_000L
        directory.listFiles()?.filter { it.lastModified() < expireBefore }?.forEach { it.delete() }
        val file = File.createTempFile("raskobki-", ".png", directory)
        val bitmap = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0xFFF3E9DA.toInt())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                color = 0xFF2C2824.toInt()
            }
            paint.textSize = 74f
            canvas.drawText(title, 360f, 340f, paint)
            paint.textSize = 38f
            canvas.drawText(puzzle.day.toString(), 360f, 450f, paint)
            paint.color = 0xFF9D430F.toInt()
            paint.textSize = 83f
            canvas.drawText(score, 360f, 700f, paint)
            paint.color = 0xFF2C2824.toInt()
            paint.textSize = 33f
            canvas.drawText("raskobki.app", 360f, 1040f, paint)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            FileProvider.getUriForFile(context, "${context.packageName}.raskobki-shares", file)
        } finally {
            bitmap.recycle()
        }
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, image)
        putExtra(Intent.EXTRA_TEXT, "$title · $score\n$url")
        clipData = ClipData.newRawUri(title, image)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chosen = session.uid?.let { uid ->
        val callback = Intent(context, RaskobkiShareReceiver::class.java).apply {
            data = "remember-share://raskobki/${UUID.randomUUID()}".toUri()
            putExtra(SHARE_UID, uid)
            putExtra(SHARE_RELEASE, puzzle.puzzleId)
        }
        PendingIntent.getBroadcast(context, 0, callback, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT)
    }
    val chooser = if (chosen == null) Intent.createChooser(send, title)
    else Intent.createChooser(send, title, chosen.intentSender)
    context.appContainer.appLock.allowExternal()
    context.startActivity(chooser)
}

class RaskobkiShareReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!intent.hasExtra(Intent.EXTRA_CHOSEN_COMPONENT)) return
        val uid = intent.getStringExtra(SHARE_UID) ?: return
        val release = intent.getStringExtra(SHARE_RELEASE) ?: return
        val repository = context.appContainer.raskobki
        val session = repository.session()
        if (session.uid == uid) repository.recordAchievements(session, release, setOf("story"))
    }
}
