package chromahub.rhythm.app.activities

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Animated Nova AI wordmark: sequentially illuminated letters with visible outward light rays. */
@Composable
fun NovaSplashBrand(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "nova-wordmark")
    val rayPulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1150, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "nova-rays"
    )

    Box(
        modifier = modifier.widthIn(min = 190.dp).height(72.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF70E8FF).copy(alpha = 0.30f * rayPulse),
                        Color(0xFF7C4DFF).copy(alpha = 0.13f * rayPulse),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.width * 0.48f
                ),
                radius = size.width * 0.48f,
                center = center
            )
            for (index in 0 until 24) {
                val angle = (2.0 * PI * index / 24.0)
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                val inner = Offset(center.x + dx * size.width * 0.30f, center.y + dy * size.height * 0.18f)
                val outer = Offset(center.x + dx * size.width * (0.43f + 0.025f * rayPulse), center.y + dy * size.height * (0.40f + 0.035f * rayPulse))
                drawLine(
                    color = Color(0xFF83EFFF).copy(alpha = 0.18f + 0.36f * rayPulse),
                    start = inner,
                    end = outer,
                    strokeWidth = 1.1f + 0.7f * rayPulse
                )
            }
        }

        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            "Nova AI".forEachIndexed { index, character ->
                val glow by transition.animateFloat(
                    initialValue = 0.42f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = 760,
                            delayMillis = index * 115,
                            easing = FastOutSlowInEasing
                        ),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "nova-letter-$index"
                )
                Text(
                    text = character.toString(),
                    color = Color.White.copy(alpha = 0.76f + 0.24f * glow),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 31.sp,
                        fontWeight = FontWeight.ExtraBold,
                        shadow = Shadow(
                            color = Color(0xFF66E8FF).copy(alpha = 0.45f + 0.50f * glow),
                            offset = Offset.Zero,
                            blurRadius = 9f + 19f * glow
                        )
                    )
                )
            }
        }
    }
}
