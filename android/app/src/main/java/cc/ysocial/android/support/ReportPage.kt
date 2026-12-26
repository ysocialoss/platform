package cc.ysocial.android.support

import cc.ysocial.shared.api.PublicReportInput
import cc.ysocial.shared.api.PublicReportReceipt
import cc.ysocial.shared.api.ReportsApi
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cc.ysocial.android.BuildConfig
import cc.ysocial.android.R
import cc.ysocial.android.post.menu.CheckRow
import cc.ysocial.android.post.menu.DestructiveButton
import cc.ysocial.android.post.menu.LegalGroundField
import cc.ysocial.android.post.menu.text
import cc.ysocial.android.settings.SettingsPage
import cc.ysocial.android.share.openInBrowser
import cc.ysocial.android.ui.components.ActionMenuItem
import cc.ysocial.android.ui.components.ActionMenuSheet
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.OutlinedButton
import cc.ysocial.android.ui.components.PredictiveBackPage
import cc.ysocial.android.ui.components.SlidingPage
import cc.ysocial.android.ui.errorMessage
import cc.ysocial.android.ui.theme.Corners
import cc.ysocial.shared.contract.LegalCategory
import cc.ysocial.shared.contract.ReportInput
import cc.ysocial.shared.contract.ReportReason
import cc.ysocial.shared.network.ApiError
import com.composables.icons.lucide.R as LucideR
import kotlinx.coroutines.launch

@Composable
fun ReportOverlay(visible: Boolean, api: ReportsApi, onClose: () -> Unit) {
    SlidingPage(visible = visible) {
        PredictiveBackPage(onBack = onClose) {
            SettingsPage(title = stringResource(R.string.report_page_title), onBack = onClose) {
                ReportForm(api)
            }
        }
    }
}

@Composable
private fun ReportForm(api: ReportsApi) {
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf(ReportReason.Illegal) }
    var legalGround by rememberSaveable { mutableStateOf<LegalCategory?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var goodFaith by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var receipt by rememberSaveable(stateSaver = ReceiptSaver) { mutableStateOf<PublicReportReceipt?>(null) }
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val done = receipt
    if (done != null) {
        ReportReceived(done)
        return
    }
    val illegal = reason == ReportReason.Illegal
    val contactOptional = illegal && legalGround == LegalCategory.ChildSexualAbuse
    val ready = url.isNotBlank() && details.trim().length >= ReportInput.ILLEGAL_DETAILS_MIN && goodFaith &&
        (contactOptional || (name.isNotBlank() && email.isNotBlank()))

    SupportForm {
        SupportText(stringResource(R.string.report_page_intro))
        SupportField(stringResource(R.string.report_page_link), url, { url = it.take(500) }, enabled = !busy, placeholder = "https://ysocial.cc/posts/…", keyboardType = KeyboardType.Uri)
        PickerField(stringResource(R.string.report_page_reason), stringResource(reason.text.first), enabled = !busy) { picking = true }
        if (illegal) LegalGroundField(legalGround, enabled = !busy) { legalGround = it }
        SupportField(
            stringResource(R.string.report_page_explanation),
            details,
            { details = it.take(ReportInput.DETAILS_MAX) },
            enabled = !busy,
            placeholder = stringResource(R.string.report_page_explanation_placeholder, ReportInput.ILLEGAL_DETAILS_MIN),
            minLines = 4,
        )
        SupportField(stringResource(R.string.support_name), name, { name = it.take(120) }, enabled = !busy, optional = contactOptional)
        SupportField(stringResource(R.string.support_email), email, { email = it.take(254) }, enabled = !busy, optional = contactOptional, keyboardType = KeyboardType.Email)
        SupportText(stringResource(R.string.report_page_privacy), small = true)
        CheckRow(stringResource(R.string.report_good_faith), goodFaith, enabled = !busy) { goodFaith = it }
        error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        DestructiveButton(
            stringResource(if (busy) R.string.report_sending else R.string.report_send),
            onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        receipt = api.reportPublicly(PublicReportInput(url, reason, details, legalGround, name, email))
                    } catch (failure: ApiError) {
                        error = errorMessage(context, failure)
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = ready && !busy,
            icon = LucideR.drawable.lucide_ic_flag,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (picking) {
        ActionMenuSheet(
            items = ReportReason.entries.map { option ->
                ActionMenuItem(
                    stringResource(option.text.first),
                    LucideR.drawable.lucide_ic_flag,
                    trailing = if (option == reason) {
                        { Icon(painterResource(LucideR.drawable.lucide_ic_check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                    } else {
                        null
                    },
                ) { reason = option }
            },
            onDismiss = { picking = false },
            title = stringResource(R.string.report_page_reason),
            mutedIcons = true,
        )
    }
}

@Composable
private fun ReportReceived(receipt: PublicReportReceipt) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = BuildConfig.API_URL.trimEnd('/') + "/report/status/" + receipt.statusToken
    val copied = stringResource(R.string.link_copied)
    SupportForm {
        Text(stringResource(R.string.report_page_received_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.report_page_received_body, receipt.reference), style = MaterialTheme.typography.bodyMedium)
        SupportText(stringResource(R.string.report_page_status_hint))
        Surface(shape = Corners.lg, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Text(link, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(12.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { openInBrowser(context, link) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.report_page_open_status))
            }
            OutlinedButton(
                onClick = {
                    clipboard.setText(AnnotatedString(link))
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.copy_link)) }
        }
    }
}

private val ReceiptSaver = androidx.compose.runtime.saveable.Saver<PublicReportReceipt?, List<String>>(
    save = { it?.let { receipt -> listOf(receipt.reference, receipt.receivedAt, receipt.statusToken) } ?: emptyList() },
    restore = { if (it.size == 3) PublicReportReceipt(it[0], it[1], it[2]) else null },
)
