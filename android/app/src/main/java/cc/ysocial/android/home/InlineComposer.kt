package cc.ysocial.android.home

import cc.ysocial.android.ui.components.QuoteMarquee
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.ysocial.android.R
import com.composables.icons.lucide.R as LucideR

private val ComposerShape = RoundedCornerShape(28.dp)
private val ToolSize = 40.dp

@Composable
fun InlineComposer(placeholder: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(ComposerShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.new_post), onClick = onOpen)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        QuoteMarquee(
            text = placeholder,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .padding(top = 8.dp, end = 8.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().offset(x = (-8).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Tool(LucideR.drawable.lucide_ic_plus)
            Box(Modifier.size(ToolSize), contentAlignment = Alignment.Center) {
                Text("GIF", color = muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
            Tool(LucideR.drawable.lucide_ic_mic)
            Tool(LucideR.drawable.lucide_ic_ellipsis)
            Spacer(Modifier.weight(1f))
            Tool(LucideR.drawable.lucide_ic_save)
            Box(
                Modifier
                    .offset(x = 8.dp)
                    .size(ToolSize)
                    .clip(CircleShape)
                    .graphicsLayer { alpha = 0.5f }
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_arrow_up),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun Tool(@DrawableRes icon: Int) {
    Box(Modifier.size(ToolSize), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}
