package cc.ysocial.android.support

import cc.ysocial.shared.api.ContactApi
import cc.ysocial.shared.api.ContactInput
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import cc.ysocial.android.R
import cc.ysocial.android.settings.SettingsPage
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.OutlinedButton
import cc.ysocial.android.ui.components.PredictiveBackPage
import cc.ysocial.android.ui.components.SlidingPage
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.shared.network.ApiError
import kotlinx.coroutines.launch

@Composable
fun ContactOverlay(visible: Boolean, api: ContactApi, onReport: () -> Unit, onClose: () -> Unit) {
    SlidingPage(visible = visible) {
        PredictiveBackPage(onBack = onClose) {
            SettingsPage(title = stringResource(R.string.contact_title), onBack = onClose) {
                ContactForm(api, onReport, onClose)
            }
        }
    }
}

@Composable
private fun ContactForm(api: ContactApi, onReport: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (sent) {
        SupportForm {
            Text(stringResource(R.string.contact_sent_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(if (email.isNotBlank()) R.string.contact_sent_reply else R.string.contact_sent_no_reply),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = { onClose(); sent = false; message = "" }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.contact_done))
            }
        }
        return
    }
    val ready = message.trim().length >= ContactInput.MESSAGE_MIN
    SupportForm {
        SupportText(stringResource(R.string.contact_intro))
        OutlinedButton(onClick = onReport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.contact_open_report)) }
        SupportField(stringResource(R.string.support_name), name, { name = it.take(100) }, enabled = !busy, optional = true)
        SupportField(stringResource(R.string.support_email), email, { email = it.take(254) }, enabled = !busy, optional = true, keyboardType = KeyboardType.Email)
        SupportField(
            stringResource(R.string.contact_message),
            message,
            { message = it.take(ContactInput.MESSAGE_MAX) },
            enabled = !busy,
            placeholder = stringResource(R.string.contact_placeholder, ContactInput.MESSAGE_MIN),
            minLines = 6,
        )
        SupportText(stringResource(R.string.contact_privacy), small = true)
        error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        api.send(ContactInput(message, name, email))
                        sent = true
                    } catch (failure: ApiError) {
                        error = errorMessage(context, failure)
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = ready && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (busy) R.string.contact_sending else R.string.contact_send)) }
    }
}
