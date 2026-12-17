package cc.ysocial.android.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun Skeleton(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.55f,
        1f,
        infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "skeletonAlpha",
    )
    Column(modifier.graphicsLayer { alpha = pulse }, content = content)
}

@Composable
fun Bone(width: Dp? = null, height: Dp = 12.dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp)) {
    Box(
        modifier
            .then(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width))
            .height(height)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape),
    )
}

@Composable
fun SkeletonPost(modifier: Modifier = Modifier, lines: Int = 2) {
    Skeleton(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Bone(36.dp, 36.dp, shape = RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Bone(84.dp, 12.dp)
                    Bone(64.dp, 10.dp)
                }
                repeat(lines) { index -> Bone(height = 11.dp, modifier = if (index == lines - 1) Modifier.padding(end = 72.dp) else Modifier) }
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { repeat(4) { Bone(22.dp, 10.dp) } }
            }
        }
    }
}

@Composable
fun SkeletonRow(modifier: Modifier = Modifier, avatar: Dp = 48.dp, circle: Boolean = false) {
    Skeleton(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Bone(avatar, avatar, shape = if (circle) CircleShape else RoundedCornerShape(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Bone(120.dp, 12.dp)
                    Bone(32.dp, 10.dp)
                }
                Bone(height = 11.dp, modifier = Modifier.padding(end = 48.dp))
            }
        }
    }
}

@Composable
fun SkeletonBubbles(modifier: Modifier = Modifier) {
    val widths = listOf(180.dp to false, 120.dp to false, 220.dp to true, 90.dp to true, 160.dp to false, 200.dp to true, 140.dp to false)
    Skeleton(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        widths.forEach { (width, mine) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                if (!mine) {
                    Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape))
                    Spacer(Modifier.width(8.dp))
                }
                Bone(width, 36.dp, shape = RoundedCornerShape(18.dp))
            }
        }
    }
}
