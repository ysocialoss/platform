package cc.ysocial.android.auth

import cc.ysocial.android.ui.components.predictiveBack
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import cc.ysocial.android.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import cc.ysocial.android.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.shared.api.InviteCheck
import cc.ysocial.shared.api.InvitesApi
import cc.ysocial.shared.network.ApiError

/** An invite link: who it's from, and the way in. [member]: whoever opened it already has an account. */
@Composable
fun InviteScreen(
    code: String,
    api: InvitesApi,
    member: Boolean,
    onSignIn: (inviter: String?) -> Unit,
    onClose: () -> Unit,
) {
    var check by remember(code) { mutableStateOf<InviteCheck?>(null) }
    var failed by remember(code) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(code, attempt) {
        failed = false
        try {
            check = api.check(code)
        } catch (_: ApiError) {
            failed = true
        }
    }
    AuthPage(Modifier.predictiveBack(onBack = onClose)) {
        val result = check
        val inviter = result?.inviter
        val name = inviter?.let { it.displayName.ifBlank { it.handle } }
        when {
            failed -> {
                Title(stringResource(R.string.invite_failed_title), stringResource(R.string.invite_failed_body))
                Button(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.try_again)) }
            }
            result == null -> CircularProgressIndicator()
            !result.valid -> Title(stringResource(R.string.invite_gone_title), stringResource(R.string.invite_gone_body))
            else -> {
                if (name != null) {
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), Alignment.Center) {
                            Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimary)
                        }
                        Column(Modifier.padding(end = 8.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.invite_from, inviter.handle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (member) {
                    Title(stringResource(R.string.invite_member_title), stringResource(R.string.invite_member_body))
                } else {
                    Title(
                        stringResource(R.string.invite_title),
                        if (name != null) stringResource(R.string.invite_spot, name) else stringResource(R.string.invite_spot_plain),
                    )
                    Button(onClick = { onSignIn(name) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Text(stringResource(R.string.invite_accept))
                    }
                }
            }
        }
        if (failed || result != null) {
            TextButton(onClick = onClose) {
                Text(stringResource(if (member) R.string.invite_go else R.string.invite_later))
            }
        }
    }
}

@Composable
private fun Title(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}
