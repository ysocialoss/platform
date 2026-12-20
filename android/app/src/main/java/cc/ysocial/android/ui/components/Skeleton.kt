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
fun SkeletonSettings(modifier: Modifier = Modifier, rows: Int = 5) {
    Skeleton(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Bone(96.dp, 10.dp, Modifier.padding(start = 4.dp, bottom = 12.dp))
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
        ) {
            repeat(rows) { index ->
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Bone(22.dp, 22.dp, shape = RoundedCornerShape(6.dp))
                    Bone(if (index % 2 == 0) 140.dp else 104.dp, 12.dp)
                }
            }
        }
    }
}

@Composable
fun SkeletonArticle(modifier: Modifier = Modifier, sections: Int = 3) {
    Skeleton(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        repeat(sections) {
            Bone(140.dp, 16.dp)
            Spacer(Modifier.height(8.dp))
            Bone(88.dp, 10.dp)
            Spacer(Modifier.height(16.dp))
            repeat(3) { line -> Bone(height = 11.dp, modifier = Modifier.padding(end = if (line == 2) 96.dp else 0.dp, bottom = 10.dp)) }
            Spacer(Modifier.height(20.dp))
        }
    }
}
