package dev.chaik.remember.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Полоса вкладок с индикатором в форме капли и точками активности. */
@Composable
internal fun <T> SegmentStrip(
    items: List<T>,
    pager: PagerState,
    label: @Composable (T) -> String,
    icon: (T) -> ImageVector,
    modifier: Modifier = Modifier,
    showActivity: (T) -> Boolean = { false },
    showDroplet: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 12.sp, letterSpacing = 0.sp)
    val position = pager.currentPage + pager.currentPageOffsetFraction
    fun emphasisAt(index: Int) = (1f - abs(position - index)).coerceIn(0f, 1f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerHigh)
            .drawBehind {
                if (!showDroplet || items.isEmpty()) return@drawBehind
                val padding = 4.dp.toPx()
                val spacing = 2.dp.toPx()
                val width = (size.width - 2 * padding - spacing * (items.size - 1)) / items.size
                val half = minOf(14.dp.toPx(), width * 0.28f)
                for (index in items.indices) {
                    val progress = emphasisAt(index)
                    if (progress == 0f) continue
                    val slot = if (layoutDirection == LayoutDirection.Ltr) index else items.lastIndex - index
                    val center = padding + width / 2 + (width + spacing) * slot
                    drawTabDroplet(center, half, progress, colors.onSurface)
                }
            }
            .then(modifier)
            .selectableGroup()
            .padding(4.dp),
    ) {
        items.forEachIndexed { index, item ->
            val emphasis = emphasisAt(index)
            val color = colors.onSurface.copy(alpha = 0.55f + 0.45f * emphasis)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = index == pager.currentPage,
                        interactionSource = null,
                        indication = null,
                        role = Role.Tab,
                        onClick = { pager.requestScrollToPage(index) },
                    ),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer { translationY = -3.dp.toPx() * emphasis },
                ) {
                    Box(Modifier.size(30.dp)) {
                        Icon(icon(item), null, tint = color, modifier = Modifier.size(30.dp))
                        if (showActivity(item)) {
                            Box(
                                Modifier.align(Alignment.TopEnd)
                                    .offset(x = 5.dp, y = (-1).dp)
                                    .size(7.dp)
                                    .background(colors.primary, CircleShape),
                            )
                        }
                    }
                    Text(
                        label(item),
                        style = labelStyle,
                        color = color,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
        }
    }
}

/** Круглая капля приближается к выступу, соединяется с ним и уходит внутрь общего контура. */
private fun DrawScope.drawTabDroplet(center: Float, maxHalfWidth: Float, progress: Float, color: Color) {
    val bottom = size.height
    val waveHeight = 7.dp.toPx() * progress
    val crest = bottom - waveHeight
    val half = maxHalfWidth * sqrt(progress)
    val wave = Path().apply {
        moveTo(center - half, bottom)
        cubicTo(center - half * 0.45f, bottom, center - half * 0.43f, crest, center, crest)
        cubicTo(center + half * 0.43f, crest, center + half * 0.45f, bottom, center + half, bottom)
        close()
    }
    drawPath(wave, color)

    if (progress == 1f) return
    val radius = 2.4.dp.toPx() * sin(PI * progress).toFloat()
    val dropY = bottom - (7.5f - 5f * progress).dp.toPx()
    val gap = crest - (dropY + radius)
    val contactRange = 0.8.dp.toPx()
    val contact = (1f - gap / contactRange).coerceIn(0f, 1f)
    val upperY = dropY + radius * 0.38f
    val lowerY = crest + waveHeight * 0.32f
    if (contact > 0f && upperY < lowerY) {
        val neck = radius * contact * 0.72f
        val span = lowerY - upperY
        val bridge = Path().apply {
            moveTo(center - neck, upperY)
            cubicTo(center - neck * 0.65f, upperY + span * 0.45f, center - neck * 0.75f, lowerY, center - neck * 1.7f, lowerY)
            lineTo(center + neck * 1.7f, lowerY)
            cubicTo(center + neck * 0.75f, lowerY, center + neck * 0.65f, upperY + span * 0.45f, center + neck, upperY)
            close()
        }
        drawPath(bridge, color)
    }
    drawCircle(color, radius, Offset(center, dropY))
}
