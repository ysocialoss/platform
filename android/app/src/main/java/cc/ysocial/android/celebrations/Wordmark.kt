package cc.ysocial.android.celebrations

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R

@Composable
fun Wordmark(modifier: Modifier = Modifier, width: Dp = 112.dp) {
    Image(
        painter = painterResource(R.drawable.wordmark),
        contentDescription = stringResource(R.string.app_name),
        contentScale = ContentScale.FillBounds,
        modifier = modifier.size(width, width * 161f / 427f),
    )
}
