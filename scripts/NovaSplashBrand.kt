package chromahub.rhythm.app.activities

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chromahub.rhythm.app.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** User-provided Nova welcome artwork with sequentially illuminated Nova AI lettering. */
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
    Box(modifier = modifier.widthIn(min = 230.dp).height(218.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height * 0.43f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF70E8FF).copy(alpha = 0.26f * rayPulse),
                        Color(0xFF7C4DFF).copy(alpha = 0.12f * rayPulse),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.width * 0.47f
                ),
                radius = size.width * 0.47f,
                center = center
            )
            for (index in 0 until 24) {
                val angle = 2.0 * PI * index / 24.0
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                drawLine(
                    color = Color(0xFF83EFFF).copy(alpha = 0.16f + 0.30f * rayPulse),
                    start = Offset(center.x + dx * size.width * 0.31f, center.y + dy * size.height * 0.22f),
                    end = Offset(center.x + dx * size.width * (0.44f + 0.02f * rayPulse), center.y + dy * size.height * (0.40f + 0.025f * rayPulse)),
                    strokeWidth = 1.0f + 0.6f * rayPulse
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Image(
                painter = painterResource(id = R.drawable.nova_splash_art),
                contentDescription = "Nova AI Music Player",
                modifier = Modifier.size(148.dp),
                contentScale = ContentScale.Fit
            )
            Row(modifier = Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                "Nova AI".forEachIndexed { index, character ->
                    val glow by transition.animateFloat(
                        initialValue = 0.42f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(760, delayMillis = index * 115, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "nova-letter-$index"
                    )
                    Text(
                        text = character.toString(),
                        color = Color.White.copy(alpha = 0.76f + 0.24f * glow),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 29.sp,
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
            Text("Smart Music • DLNA", color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.labelMedium)
        }
    }
}
