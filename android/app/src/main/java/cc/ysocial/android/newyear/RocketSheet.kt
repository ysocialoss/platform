package cc.ysocial.android.newyear

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.celebrations.animationsOff
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.OutlinedButton
import cc.ysocial.android.ui.components.Sheet
import cc.ysocial.android.ui.components.SheetTitleStyle
import cc.ysocial.android.ui.theme.Corners
import cc.ysocial.shared.contract.Rocket
import cc.ysocial.shared.contract.RocketColor
import cc.ysocial.shared.contract.RocketLength
import cc.ysocial.shared.contract.RocketShape
import cc.ysocial.shared.contract.RocketTrail
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.launch

private val Night = Brush.verticalGradient(listOf(Color(0xFF0A1711), Color(0xFF12291C)))
private val TileNight = Color(0xFF0E1F16)
private val InviteRocket = Rocket(RocketLength.MEDIUM, RocketShape.HAT, RocketColor.GOLD, RocketTrail.SPARKS)

/** The invitation to build a rocket, then the builder, in one sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RocketSheet(newYear: NewYearController) {
    val step = newYear.step ?: return
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { newYear.close() } }
    Sheet(onDismiss = newYear::close, state = state) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (step) {
                RocketStep.Invite -> Invite(onDismiss = close, onStart = newYear::accept)
                RocketStep.Build -> Builder(newYear, onSaved = close)
            }
        }
    }
}

@Composable
private fun Invite(onDismiss: () -> Unit, onStart: () -> Unit) {
    Flight(InviteRocket, confetti = true, Modifier.height(224.dp))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.rocket_invite_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.rocket_invite_text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onDismiss, Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.rocket_dismiss)) }
        Button(onStart, Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.rocket_start)) }
    }
}

@Composable
private fun Builder(newYear: NewYearController, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rocket by remember { mutableStateOf(newYear.mine?.rocket ?: DefaultRocket) }
    var saving by remember { mutableStateOf(false) }
    Text(stringResource(R.string.rocket_yours), style = SheetTitleStyle, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Flight(rocket, confetti = false, Modifier.height(208.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice(R.string.rocket_length) {
            RocketLength.entries.forEach { option ->
                Tile(rocket.copy(length = option), Shown.Whole, label(option), option == rocket.length, Modifier.weight(1f)) { rocket = rocket.copy(length = option) }
            }
        }
        Choice(R.string.rocket_shape) {
            RocketShape.entries.forEach { option ->
                Tile(rocket.copy(length = RocketLength.SHORT, shape = option), Shown.Shape, label(option), option == rocket.shape, Modifier.weight(1f)) { rocket = rocket.copy(shape = option) }
            }
        }
        Choice(R.string.rocket_color) {
            RocketColor.entries.forEach { option ->
                Swatch(option, label(option), option == rocket.color, Modifier.weight(1f)) { rocket = rocket.copy(color = option) }
            }
        }
        Choice(R.string.rocket_trail) {
            RocketTrail.entries.forEach { option ->
                Tile(DefaultRocket.copy(color = rocket.color, trail = option), Shown.Trail, label(option), option == rocket.trail, Modifier.weight(1f)) { rocket = rocket.copy(trail = option) }
            }
        }
    }
    Button(
        onClick = {
            saving = true
            scope.launch {
                if (newYear.save(rocket)) {
                    Toast.makeText(context, R.string.rocket_saved, Toast.LENGTH_SHORT).show()
                    onSaved()
                }
                saving = false
            }
        },
        enabled = !saving && newYear.builderOpen,
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
        Text(stringResource(if (newYear.builderOpen) R.string.rocket_save else R.string.rocket_locked))
    }
}

@Composable
private fun Choice(title: Int, options: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.width(60.dp))
        Row(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = options)
    }
}

private enum class Shown { Whole, Shape, Trail }

@Composable
private fun Tile(rocket: Rocket, shown: Shown, name: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val density = LocalDensity.current.density
    val picture = remember(rocket, density) { if (shown == Shown.Trail) null else RocketPicture(rocket, 0.5f * density) }
    val brush = remember { RocketBrush() }
    val edge by animateColorAsState(if (selected) Color(Ink.Green) else Color.Transparent, label = "tile")
    Canvas(
        modifier
            .height(48.dp)
            .clip(Corners.lg)
            .background(TileNight)
            .border(2.dp, edge, Corners.lg)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = name },
    ) {
        scale(density, Offset.Zero) {
            drawIntoCanvas {
                val c = it.nativeCanvas
                val (w, h) = size.width / density to size.height / density
                if (picture == null) {
                    brush.trail(c, rocket, w / 2, -4f, 0.62f, t = 1.3f, reach = 80f)
                } else {
                    val scale = if (shown == Shown.Whole) 0.4f else 0.48f
                    brush.still(c, picture, w / 2, h / 2 + rocket.height * scale / 2, scale)
                }
            }
        }
    }
}

@Composable
private fun Swatch(color: RocketColor, name: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val ring by animateColorAsState(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, label = "swatch")
    Box(
        modifier
            .height(40.dp)
            .clip(Corners.lg)
            .background(ring)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).drawBehind {
                drawRect(Color(color.palette.a))
                val half = Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                clipPath(half) { drawRect(Color(color.palette.b)) }
            },
        )
    }
}

@Composable
private fun label(length: RocketLength) = stringResource(
    when (length) {
        RocketLength.SHORT -> R.string.rocket_short
        RocketLength.MEDIUM -> R.string.rocket_medium
        RocketLength.LONG -> R.string.rocket_long
    },
)

@Composable
private fun label(shape: RocketShape) = stringResource(
    when (shape) {
        RocketShape.CLASSIC -> R.string.rocket_classic
        RocketShape.HAT -> R.string.rocket_hat
        RocketShape.BOTTLE -> R.string.rocket_bottle
        RocketShape.BULB -> R.string.rocket_bulb
    },
)

@Composable
private fun label(color: RocketColor) = stringResource(
    when (color) {
        RocketColor.GOLD -> R.string.rocket_gold
        RocketColor.GREEN -> R.string.rocket_green
        RocketColor.CORAL -> R.string.rocket_coral
        RocketColor.PINK -> R.string.rocket_pink
        RocketColor.WHITE -> R.string.rocket_white
        RocketColor.FOREST -> R.string.rocket_forest
    },
)

@Composable
private fun label(trail: RocketTrail) = stringResource(
    when (trail) {
        RocketTrail.SPARKS -> R.string.rocket_sparks
        RocketTrail.RIBBON -> R.string.rocket_ribbon
        RocketTrail.STARS -> R.string.rocket_stars
        RocketTrail.BUBBLES -> R.string.rocket_bubbles
    },
)

private class Speck(val x: Float, val y: Float, val depth: Float)

private class Floating(val kind: Int, val x: Float, val y: Float, val size: Float, val turn: Float)

/** A rocket on its way through the night. */
@Composable
private fun Flight(rocket: Rocket, confetti: Boolean, modifier: Modifier = Modifier) {
    val still = animationsOff()
    val density = LocalDensity.current.density
    val picture = remember(rocket, density) { RocketPicture(rocket, 1.6f * density) }
    val brush = remember { RocketBrush() }
    val bits = remember { ConfettiBrush() }
    val specks = remember { List(46) { Speck(Random.nextFloat(), Random.nextFloat(), 0.3f + Random.nextFloat() * 0.7f) } }
    val pieces = remember {
        // Around the rocket, not on it.
        List(26) {
            val left = it % 2 == 0
            Floating(it, if (left) Random.nextFloat() * 0.38f else 0.62f + Random.nextFloat() * 0.38f, Random.nextFloat(), 0.8f + Random.nextFloat() * 0.6f, Random.nextFloat() * 360)
        }
    }
    var time by remember { mutableFloatStateOf(1f) }
    var since by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(rocket) { since = time }
    LaunchedEffect(still) {
        val began = time
        var first = 0L
        while (!still) withFrameNanos { now ->
            if (first == 0L) first = now
            time = began + (now - first) / 1e9f
        }
    }
    Canvas(modifier.fillMaxWidth().clip(Corners.xl).background(Night)) {
        val t = time
        scale(density, Offset.Zero) {
            val (w, h) = size.width / density to size.height / density
            specks.forEach {
                drawCircle(Color.White.copy(alpha = 0.25f + it.depth * 0.5f), 0.5f + it.depth * 0.7f, Offset(it.x * w, (it.y * h + t * 38 * it.depth) % h))
            }
            drawIntoCanvas { canvas ->
                val c = canvas.nativeCanvas
                if (confetti) pieces.forEach {
                    val y = (it.y * (h + 40) + t * 16 * it.size) % (h + 40) - 20
                    bits.draw(c, it.kind, it.x * w + sin(t + it.turn) * 5, y, it.size, it.turn + t * 24, flip = 0.8f + 0.2f * sin(t * 2 + it.turn))
                }
                // A little hop when something about it changed.
                val hop = min(1f, (t - since) / 0.45f).let { sin(it * 3.1416f) * if (since > 0) 1f else 0f }
                val scale = 1.18f + hop * 0.12f
                val tilt = if (confetti) 0.28f else sin(t * 1.4f) * 0.05f
                val x = w / 2 + sin(t * 1.1f) * 5
                val y = h / 2 + rocket.height * scale / 2 - 12 + sin(t * 1.7f) * 4 - hop * 8
                c.save()
                c.rotate(tilt * 57.3f, x, y)
                brush.trail(c, rocket, x, y, scale, t, reach = 110f)
                brush.rocket(c, picture, x, y, scale, t, tilt = 0f)
                c.restore()
            }
        }
    }
}
