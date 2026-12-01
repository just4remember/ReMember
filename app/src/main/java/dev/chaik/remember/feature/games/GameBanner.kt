package dev.chaik.remember.feature.games

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun GameBanner(
    event: Any?,
    onDismiss: () -> Unit,
    shape: Shape,
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(event) {
        if (event != null) {
            drag.snapTo(Offset.Zero)
            delay(3_000)
            dismiss()
        }
    }
    AnimatedVisibility(
        visible = event != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        Surface(
            shape = shape,
            color = color,
            shadowElevation = 3.dp,
            modifier = Modifier
                .offset { IntOffset(drag.value.x.roundToInt(), drag.value.y.roundToInt()) }
                .pointerInput(event) {
                    if (event == null) return@pointerInput
                    val threshold = 48.dp.toPx()
                    detectDragGestures(
                        onDragEnd = {
                            if (drag.value.getDistance() > threshold) dismiss()
                            else scope.launch { drag.animateTo(Offset.Zero) }
                        },
                        onDragCancel = { scope.launch { drag.animateTo(Offset.Zero) } },
                        onDrag = { change, amount ->
                            change.consume()
                            scope.launch { drag.snapTo(drag.value + amount) }
                        },
                    )
                },
            content = content,
        )
    }
}
