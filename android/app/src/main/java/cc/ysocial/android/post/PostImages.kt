package cc.ysocial.android.post

import androidx.compose.foundation.border
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeInput
import kotlin.math.abs
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import android.view.WindowManager
import android.view.ViewGroup
import android.graphics.drawable.ColorDrawable
import cc.ysocial.android.ui.theme.Corners
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.ysocial.android.R
import cc.ysocial.shared.contract.PostGif
import cc.ysocial.shared.contract.PostImage
import cc.ysocial.shared.media.Blurhash
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import cc.ysocial.android.feed.LocalTrackPost
import cc.ysocial.shared.api.FeedEventType

internal val AttachmentShape = Corners.xl
private val ImageShape = Corners.xl
private val MaxImageHeight = 384.dp
internal val CompactImageHeight = 160.dp

/**
 * A post's images, each at its own shape and no taller than [maxHeight]; two to a row when there
 * are several. The blurhash shows until the image fades in. Tapping one opens them full screen.
 */
@Composable
internal fun PostImages(images: List<PostImage>, modifier: Modifier = Modifier, compact: Boolean = false) {
    val media = LocalPostMedia.current ?: return
    val maxHeight = if (compact) CompactImageHeight else MaxImageHeight
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    val single = images.size == 1
    val label = { index: Int ->
        if (single) R.string.post_image to emptyArray<Any>() else R.string.post_image_of to arrayOf<Any>(index + 1, images.size)
    }
    if (single) {
        val image = images.first()
        val (res, args) = label(0)
        PostImageTile(
            model = media.image(image.id),
            image = image,
            maxHeight = maxHeight,
            contentDescription = stringResource(R.string.post_open_image, stringResource(res, *args)),
            onClick = { open = 0 },
            modifier = modifier.widthIn(max = 576.dp),
        )
    } else {
        ImageCarousel(
            images = images,
            maxHeight = maxHeight,
            model = { media.image(it.id) },
            description = { index ->
                val (res, args) = label(index)
                stringResource(R.string.post_open_image, stringResource(res, *args))
            },
            onOpen = { open = it },
            modifier = modifier.widthIn(max = 576.dp),
        )
    }
    val track = LocalTrackPost.current
    LaunchedEffect(open) { if (open != null) track(FeedEventType.MediaOpen, null, null) }
    open?.let { start ->
        ImageViewer(
            images = images.map { media.image(it.id) },
            startIndex = start.coerceIn(0, images.lastIndex),
            onDismiss = { open = null },
        )
    }
}

/** One image: as wide as it is (at most [maxHeight] tall), on its blurhash until it has loaded. */
@Composable
private fun PostImageTile(model: String, image: PostImage, maxHeight: Dp, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ratio = image.aspectRatio
    val width = image.width
    val tap = Modifier
        .clip(ImageShape)
        .clickable(onClick = onClick)
        .semantics {
            role = Role.Button
            this.contentDescription = contentDescription
        }
    if (ratio == null || width == null) {
        // Unknown size: the image sets its own shape once it loads.
        AutoSizedImage(model, null, maxHeight, ContentScale.Fit, modifier.then(tap))
        return
    }
    val placeholder = rememberBlurhash(image.blurhash)
    var loaded by remember(model) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (loaded) 1f else 0f, tween(300), label = "image")
    Box(
        modifier
            .widthIn(max = minOf(width.dp, maxHeight * ratio))
            .fillMaxWidth()
            .aspectRatio(ratio)
            .then(tap)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (placeholder != null && alpha < 1f) {
            Image(placeholder, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        }
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            modifier = Modifier.fillMaxSize().alpha(alpha),
        )
    }
}

@Composable
private fun ImageCarousel(
    images: List<PostImage>,
    maxHeight: Dp,
    model: (PostImage) -> String,
    description: @Composable (Int) -> String,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState { images.size }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val pageWidth = maxWidth * 0.86f
            val ratio = images.firstNotNullOfOrNull { it.aspectRatio } ?: (4f / 3f)
            val height = (pageWidth / ratio.coerceIn(0.6f, 2.4f)).coerceIn(CompactImageHeight, maxHeight)
            HorizontalPager(
                state = pager,
                pageSize = PageSize.Fixed(pageWidth),
                pageSpacing = 8.dp,
                modifier = Modifier.fillMaxWidth().height(height),
            ) { page ->
                CarouselTile(model(images[page]), images[page], description(page)) { onOpen(page) }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            repeat(images.size) { dot ->
                val active = dot == pager.currentPage
                Box(
                    Modifier
                        .size(width = if (active) 14.dp else 5.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 0.8f else 0.25f)),
                )
            }
        }
    }
}

@Composable
private fun CarouselTile(model: String, image: PostImage, contentDescription: String, onClick: () -> Unit) {
    val placeholder = rememberBlurhash(image.blurhash)
    var loaded by remember(model) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (loaded) 1f else 0f, tween(300), label = "carousel")
    Box(
        Modifier
            .fillMaxSize()
            .clip(ImageShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
    ) {
        if (placeholder != null && alpha < 1f) {
            Image(placeholder, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        }
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            modifier = Modifier.fillMaxSize().alpha(alpha),
        )
    }
}

/** A GIF at its own shape, up to [maxHeight] tall. */
@Composable
internal fun GifAttachment(gif: PostGif, modifier: Modifier = Modifier, maxHeight: Dp = MaxImageHeight) {
    val media = LocalPostMedia.current ?: return
    val url = media.gif(gif.url) ?: return
    AutoSizedImage(url, gif.title, maxHeight, ContentScale.Fit, modifier.clip(ImageShape))
}

/** An image that takes its own shape once loaded: as wide as it can be, no taller than [maxHeight]. */
@Composable
internal fun AutoSizedImage(model: Any, contentDescription: String?, maxHeight: Dp, scale: ContentScale, modifier: Modifier = Modifier) {
    val painter = rememberAsyncImagePainter(model)
    val state by painter.state.collectAsState()
    val ratio = (state as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize
        ?.takeIf { it.width > 0f && it.height > 0f }
        ?.let { it.width / it.height }
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = scale,
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentWidth(Alignment.Start)
            .heightIn(max = maxHeight)
            .aspectRatio((ratio ?: 4f / 3f).coerceIn(0.2f, 5f))
            .then(modifier)
            .then(if (ratio == null) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier),
    )
}

/** [hash] decoded to a small image to stretch over a loading picture, or null. */
@Composable
internal fun rememberBlurhash(hash: String?): Painter? = remember(hash) {
    val pixels = hash?.let { Blurhash.decode(it, BLURHASH_SIZE, BLURHASH_SIZE) } ?: return@remember null
    BitmapPainter(Bitmap.createBitmap(pixels, BLURHASH_SIZE, BLURHASH_SIZE, Bitmap.Config.ARGB_8888).asImageBitmap())
}

private const val BLURHASH_SIZE = 32

@Composable
internal fun ImageViewer(images: List<String>, startIndex: Int, onDismiss: () -> Unit) {
    val media = LocalPostMedia.current ?: return
    ImageViewer(images, startIndex, onDismiss) { page ->
        val url = images[page]
        val file = media.download(url)
        file.bytes to "ysocial-image-${url.substringAfterLast('/').take(8)}.${file.extension}"
    }
}

@Composable
internal fun ImageViewer(images: List<Any>, startIndex: Int, onDismiss: () -> Unit, download: suspend (page: Int) -> Pair<ByteArray, String>) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setDimAmount(0f)
                setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                attributes = attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
            }
        }
        val pager = rememberPagerState(initialPage = startIndex) { images.size }
        val zoomStates = remember { mutableStateMapOf<Int, ZoomableState>() }
        val zoom = zoomStates[pager.currentPage]
        val zoomed = (zoom?.zoomFraction ?: 0f) > 0.01f
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        val density = LocalDensity.current
        val dismissDistance = with(density) { 120.dp.toPx() }
        val drag = remember { Animatable(0f) }
        val glass = rememberHazeState()
        val progress = (abs(drag.value) / (dismissDistance * 3)).coerceIn(0f, 1f)
        val failed = stringResource(R.string.post_image_download_failed)
        var downloading by remember { mutableStateOf<ByteArray?>(null) }
        var busy by remember { mutableStateOf(false) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
            val bytes = downloading
            downloading = null
            if (uri == null || bytes == null) return@rememberLauncherForActivityResult
            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                .onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 1f - progress))
                .draggable(
                    orientation = Orientation.Vertical,
                    enabled = !zoomed,
                    state = rememberDraggableState { delta -> scope.launch { drag.snapTo(drag.value + delta) } },
                    onDragStopped = { velocity ->
                        if (abs(drag.value) > dismissDistance || abs(velocity) > 2400f) {
                            onDismiss()
                        } else {
                            drag.animateTo(0f, spring(dampingRatio = 0.8f))
                        }
                    },
                ),
        ) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed,
                modifier = Modifier.fillMaxSize().hazeSource(glass).graphicsLayer {
                    translationY = drag.value
                    val shrink = 1f - progress * 0.15f
                    scaleX = shrink
                    scaleY = shrink
                },
            ) { page ->
                val state = rememberZoomableState(ZoomSpec(maxZoomFactor = MAX_ZOOM))
                LaunchedEffect(state) { zoomStates[page] = state }
                LaunchedEffect(pager.currentPage) { if (pager.currentPage != page) state.resetZoom(snap()) }
                ZoomableAsyncImage(
                    model = images[page],
                    contentDescription = stringResource(R.string.post_image_of, page + 1, images.size),
                    state = rememberZoomableImageState(state),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .alpha(1f - progress)
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 12.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (images.size > 1) "${pager.currentPage + 1} / ${images.size}" else "",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ViewerButton(glass, LucideR.drawable.lucide_ic_download, stringResource(R.string.post_image_download), enabled = !busy) {
                        busy = true
                        scope.launch {
                            try {
                                val (bytes, name) = download(pager.currentPage)
                                downloading = bytes
                                save.launch(name)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                            } finally {
                                busy = false
                            }
                        }
                    }
                    ViewerButton(glass, LucideR.drawable.lucide_ic_minus, stringResource(R.string.post_image_zoom_out), enabled = zoomed) {
                        scope.launch { zoom?.zoomBy(1 / ZOOM_STEP) }
                    }
                    ViewerButton(glass, LucideR.drawable.lucide_ic_plus, stringResource(R.string.post_image_zoom_in)) {
                        scope.launch { zoom?.zoomBy(ZOOM_STEP) }
                    }
                    ViewerButton(glass, LucideR.drawable.lucide_ic_rotate_ccw, stringResource(R.string.post_image_zoom_reset), enabled = zoomed) {
                        scope.launch { zoom?.resetZoom() }
                    }
                    ViewerButton(glass, LucideR.drawable.lucide_ic_x, stringResource(R.string.post_image_close), onClick = onDismiss)
                }
            }
            if (images.size > 1) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .alpha(1f - progress)
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    repeat(images.size) { dot ->
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (dot == pager.currentPage) Color.White else Color.White.copy(alpha = 0.35f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerButton(glass: HazeState, icon: Int, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .hazeBlur(input = HazeInput.Sources(glass), style = ViewerGlass)
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

private const val MAX_ZOOM = 6f
private val ViewerGlass = HazeBlurStyle {
    blurRadius(18.dp)
    noiseFactor(0f)
    colorEffects(listOf(HazeColorEffect.tint(Color.White.copy(alpha = 0.14f))))
    fallbackColorEffect(HazeColorEffect.tint(Color(0xCC2A2A2A)))
}
private const val ZOOM_STEP = 1.6f
