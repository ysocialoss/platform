package cc.ysocial.android.post.composer

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import cc.ysocial.android.R
import cc.ysocial.android.dm.GifSearchSheet
import cc.ysocial.shared.api.PostImagesApi

@Stable
internal class ComposerTools(
    val pickImages: () -> Unit,
    val pickAudio: () -> Unit,
    val record: () -> Unit,
) {
    var gifPicker by mutableStateOf(false)
    var songPicker by mutableStateOf(false)
    var draftsOpen by mutableStateOf(false)
}

@Composable
internal fun rememberComposerTools(controller: PostComposerController): ComposerTools {
    val context = LocalContext.current
    controller.notice?.let { notice ->
        val text = messageText(notice)
        LaunchedEffect(notice) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            controller.consumeNotice()
        }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(PostImagesApi.MAX_IMAGES),
    ) { controller.addImages(it) }
    val singlePhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { controller.addImages(listOf(it)) }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(controller::addAudio)
    }
    val micNeeded = stringResource(R.string.composer_microphone_needed)
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.startRecording() else Toast.makeText(context, micNeeded, Toast.LENGTH_LONG).show()
    }
    return remember(controller) {
        ComposerTools(
            pickImages = {
                val room = PostImagesApi.MAX_IMAGES - controller.images.size
                val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                if (room >= 2) photoPicker.launch(request) else if (room == 1) singlePhotoPicker.launch(request)
            },
            pickAudio = { audioPicker.launch(arrayOf("audio/*")) },
            record = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (granted) controller.startRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            },
        )
    }
}

@Composable
internal fun ComposerToolSheets(controller: PostComposerController, tools: ComposerTools) {
    if (tools.gifPicker) {
        GifSearchSheet(
            gifs = controller.gifsApi,
            baseUrl = controller.baseUrl,
            onPick = {
                controller.pickGif(it)
                tools.gifPicker = false
            },
            onDismiss = { tools.gifPicker = false },
        )
    }
    if (tools.songPicker) SongPickerSheet(controller, onDismiss = { tools.songPicker = false })
    if (tools.draftsOpen) DraftsSheet(controller, onDismiss = { tools.draftsOpen = false })
    controller.cropping?.let { image ->
        ImageCropDialog(load = { controller.bitmap(image) }, onSave = controller::saveCrop, onDismiss = controller::cancelCrop)
    }
}
