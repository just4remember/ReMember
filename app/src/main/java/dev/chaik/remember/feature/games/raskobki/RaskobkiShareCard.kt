package dev.chaik.remember.feature.games.raskobki

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Base64
import coil3.Image
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.svg.SvgDecoder
import dev.chaik.remember.R
import dev.chaik.remember.appContainer
import dev.chaik.remember.core.raskobki.RaskobkiGrade
import dev.chaik.remember.core.raskobki.RaskobkiPuzzle
import dev.chaik.remember.core.raskobki.RaskobkiRepository
import dev.chaik.remember.core.raskobki.RaskobkiState
import dev.chaik.remember.core.raskobki.raskobkiStreak
import dev.chaik.remember.core.raskobki.raskobkiToday
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException

private const val ART_WIDTH = 460
private const val ART_HEIGHT = 274
// Координаты полей сохранены в масштабе исходного макета 720 × 1280.
private const val CARD_SCALE = 0.8f
private const val INK = 0xFF241F1A.toInt()
private const val CREAM = 0xFFFFF4E4.toInt()
private val ReleaseDate = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru"))

internal data class RaskobkiSharePlayer(val name: String, val streak: String, val avatar: Bitmap?)

internal suspend fun loadRaskobkiSharePlayer(
    context: Context,
    session: RaskobkiRepository.Session,
): RaskobkiSharePlayer {
    val repository = context.appContainer.raskobki
    val account = repository.account.value?.takeIf { repository.session() == session }
    val name = if (account == null) context.getString(R.string.raskobki_share_guest)
    else account.name?.trim()?.takeIf(String::isNotEmpty) ?: context.getString(R.string.raskobki_no_name)
    val days = raskobkiStreak(repository.progress.value, raskobkiToday(), repository.catalog.value.skippedDays).size
    val streak = "$days ${context.resources.getQuantityString(R.plurals.raskobki_days_word, days)}"
    val avatar = account?.avatar?.let { settings ->
        try {
            val png = repository.avatarRenderer.render(settings, squareBackground = true).png
            val bytes = Base64.decode(png, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
    return RaskobkiSharePlayer(name, streak, avatar)
}

internal suspend fun loadRaskobkiShareArtwork(context: Context, puzzle: RaskobkiPuzzle): Image? {
    val file = context.appContainer.raskobki.cardArt(puzzle) ?: return null
    val request = ImageRequest.Builder(context)
        .data(file)
        .size((ART_WIDTH * CARD_SCALE).toInt(), (ART_HEIGHT * CARD_SCALE).toInt())
        .scale(Scale.FIT)
        .allowHardware(false)
        .decoderFactory(SvgDecoder.Factory())
        .build()
    return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image
}

internal fun renderRaskobkiShareCard(
    context: Context,
    puzzle: RaskobkiPuzzle,
    state: RaskobkiState,
    artwork: Image?,
    player: RaskobkiSharePlayer,
): Bitmap {
    // FigCraft, «Карточка результата Ра[скобок]». Экспортированы только постоянные слои.
    val bitmap = BitmapFactory.decodeResource(
        context.resources,
        R.drawable.raskobki_share_template,
        BitmapFactory.Options().apply { inMutable = true },
    )
    try {
        val canvas = Canvas(bitmap)
        canvas.scale(CARD_SCALE, CARD_SCALE)
        val inter = checkNotNull(context.resources.getFont(R.font.inter))
        val bold = Typeface.create(inter, 700, false)
        val grade = RaskobkiGrade.of(state.score)

        if (artwork != null && artwork.width > 0 && artwork.height > 0) {
            val scale = minOf(ART_WIDTH.toFloat() / artwork.width, ART_HEIGHT.toFloat() / artwork.height)
            val saved = canvas.save()
            canvas.translate(
                130f + (ART_WIDTH - artwork.width * scale) / 2f,
                210f + (ART_HEIGHT - artwork.height * scale) / 2f,
            )
            canvas.scale(scale, scale)
            artwork.draw(canvas)
            canvas.restoreToCount(saved)
        }

        canvas.drawField(puzzle.day.format(ReleaseDate), 672f, 53f, 262f, 23f, 26f, inter,
            0xFF675A4D.toInt(), Paint.Align.RIGHT)
        canvas.drawPlayer(player, bold, Typeface.create(inter, 600, false))
        canvas.drawField(state.score.toString(), 74f, 573f, 116f, 82f, 94f, bold, CREAM)
        canvas.drawField(grade.roman, 334f, 535f, 310f, 47f, 53f, bold, 0xFFF4B382.toInt())
        canvas.drawField(grade.title, 336f, 589f, 308f, 27f, 31f, bold, CREAM)
        canvas.drawGradeNote(grade, inter)

        canvas.drawField(raskobkiTime(state.e), 48f, 851f, 276f, 51f, 58f, bold)
        canvas.drawField(state.w.toString(), 386f, 851f, 276f, 51f, 58f, bold)
        canvas.drawField(state.h.size.toString(), 48f, 971f, 276f, 51f, 58f, bold)
        canvas.drawField(state.rv.size.toString(), 386f, 971f, 276f, 51f, 58f, bold)
        return bitmap
    } catch (error: Throwable) {
        bitmap.recycle()
        throw error
    }
}

private fun Canvas.drawPlayer(player: RaskobkiSharePlayer, bold: Typeface, medium: Typeface) {
    val avatar = player.avatar
    if (avatar == null) {
        drawField(player.name.take(1).uppercase(), 507f, 115f, 44f, 25f, 54f, bold, align = Paint.Align.CENTER)
    } else {
        val saved = save()
        clipPath(Path().apply { addCircle(507f, 142f, 27f, Path.Direction.CW) })
        drawBitmap(avatar, null, RectF(480f, 115f, 534f, 169f), Paint(Paint.FILTER_BITMAP_FLAG))
        restoreToCount(saved)
    }
    drawField(player.name, 550f, 115f, 122f, 24f, 29f, bold)
    drawField(player.streak, 572f, 148f, 100f, 18f, 22f, medium, 0xFF983F26.toInt())
}

private fun Canvas.drawField(
    value: String,
    x: Float,
    y: Float,
    maxWidth: Float,
    size: Float,
    lineHeight: Float,
    font: Typeface,
    color: Int = INK,
    align: Paint.Align = Paint.Align.LEFT,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textSize = size
        this.color = color
        textAlign = align
    }
    val width = paint.measureText(value)
    if (width > maxWidth) paint.textSize *= maxWidth / width
    val metrics = paint.fontMetrics
    drawText(value, x, y + (lineHeight - metrics.ascent - metrics.descent) / 2f, paint)
}

private fun Canvas.drawGradeNote(grade: RaskobkiGrade, font: Typeface) {
    val note = if (grade == RaskobkiGrade.I) "Факт раскрыт с трудом,\nно находка всё равно состоялась." else grade.note
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textSize = 19f
        color = 0xFFE9D1BA.toInt()
    }
    val metrics = paint.fontMetrics
    val lineHeight = 21f
    val spacing = lineHeight - (metrics.descent - metrics.ascent)
    val layout = StaticLayout.Builder.obtain(note, 0, note.length, paint, 310)
        .setIncludePad(false)
        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
        .setLineSpacing(spacing, 1f)
        .setMaxLines(3)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    val saved = save()
    translate(336f, 636f + spacing / 2f)
    layout.draw(this)
    restoreToCount(saved)
}
