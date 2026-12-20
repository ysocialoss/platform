package cc.ysocial.android.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import cc.ysocial.android.R
import cc.ysocial.android.ui.components.AlertDialog
import cc.ysocial.android.ui.components.AppTextField
import cc.ysocial.android.ui.components.Button
import cc.ysocial.android.ui.components.TextButton
import cc.ysocial.shared.contract.StagingPersona
import cc.ysocial.shared.network.ApiError

@Composable
internal fun StagingLoginDialog(
    loadPersonas: suspend () -> List<StagingPersona>,
    busy: Boolean,
    error: AuthError?,
    onSignIn: (persona: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var personas by remember { mutableStateOf<List<StagingPersona>?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    LaunchedEffect(Unit) {
        try {
            personas = loadPersonas().also { picked = it.firstOrNull()?.name }
        } catch (_: ApiError) {
            unavailable = true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.staging_login_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    unavailable -> Text(stringResource(R.string.staging_login_unavailable))
                    personas == null -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else -> {
                        Column(Modifier.selectableGroup()) {
                            personas.orEmpty().forEach { persona ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .selectable(picked == persona.name, enabled = !busy, role = Role.RadioButton) { picked = persona.name }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = picked == persona.name, onClick = null)
                                    Column(Modifier.padding(start = 12.dp)) {
                                        Text("@${persona.name}", style = MaterialTheme.typography.titleSmall)
                                        Text(persona.description, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        AppTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.staging_login_password)) },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ErrorText(error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { picked?.let { onSignIn(it, password.text) } },
                enabled = !busy && picked != null && password.text.isNotEmpty(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.continue_label))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
