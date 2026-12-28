package com.campusfold.tracker.ui.components

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

/**
 * Checks whether the user has disabled system animator scale (reduced motion).
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Tactile spring press scale (GPU-only via graphicsLayer).
 */
fun Modifier.springPress(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.965f
): Modifier = composed {
    if (rememberReducedMotion()) return@composed this
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "springPressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Smoothly animates currency values with tabular numerals (`tnum`) to prevent jitter.
 */
@Composable
fun AnimatedCurrencyText(
    targetAmount: Double,
    modifier: Modifier = Modifier,
    prefix: String = "₹",
    maxFractionDigits: Int = 0,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current
) {
    val animatedVal by animateFloatAsState(
        targetValue = targetAmount.toFloat(),
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "currencyCountUp"
    )

    val formatter = remember(maxFractionDigits) {
        NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            minimumFractionDigits = maxFractionDigits
            maximumFractionDigits = maxFractionDigits
        }
    }

    val formatted = formatter.format(animatedVal.toDouble())
    val mergedStyle = style.copy(
        fontFeatureSettings = "tnum",
        fontSize = if (fontSize != TextUnit.Unspecified) fontSize else style.fontSize,
        fontWeight = fontWeight ?: style.fontWeight,
        color = if (color != Color.Unspecified) color else style.color
    )

    Text(
        text = "$prefix$formatted",
        style = mergedStyle,
        maxLines = 1,
        modifier = modifier
    )
}

/**
 * GPU-accelerated staggered entrance for list items and dashboard sections.
 * Non-blocking: items are interactive immediately.
 */
@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (rememberReducedMotion()) {
        Box(modifier = modifier) {
            content()
        }
        return
    }
    var visible by remember { mutableStateOf(false) }
    val clampedIndex = index.coerceIn(0, 7)

    LaunchedEffect(Unit) {
        if (clampedIndex > 0) {
            delay((clampedIndex * 36L).coerceAtMost(240L))
        }
        visible = true
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "staggerAlpha"
    )
    val offsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 18f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "staggerOffsetY"
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.975f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "staggerScale"
    )

    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            this.translationY = offsetY
            this.scaleX = scale
            this.scaleY = scale
        }
    ) {
        content()
    }
}

/**
 * Infinite subtle pulsing dot for live sync / connected indicators.
 */
@Composable
fun LivePulseDot(
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier
) {
    if (rememberReducedMotion()) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "livePulse")
    val scale by transition.animateFloat(
        initialValue = 0.8f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(CircleShape)
            .background(color)
    )
}
