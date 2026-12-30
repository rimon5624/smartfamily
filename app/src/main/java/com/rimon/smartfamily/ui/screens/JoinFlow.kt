package com.rimon.smartfamily.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rimon.smartfamily.R
import com.rimon.smartfamily.ui.JoinStage
import com.rimon.smartfamily.ui.JoinState
import com.rimon.smartfamily.ui.JoinViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** The stages of joining, each with its own sign: done, running now, failed or still ahead. */
@Composable
fun StepList(s: JoinState) {
    if (s.step < 0) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().testTag("join_steps")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            s.steps.forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        when {
                            i < s.step -> Icon(Icons.Outlined.CheckCircle, stringResource(R.string.jn_state_done), tint = MaterialTheme.colorScheme.secondary)
                            i == s.step && s.error != null -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.jn_state_error), tint = MaterialTheme.colorScheme.error)
                            i == s.step && (s.busy || s.stage == JoinStage.WAITING) -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                    Text(stringResource(t), style = MaterialTheme.typography.bodyLarge, color = if (i > s.step) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun Problem(s: JoinState, onRetry: () -> Unit) {
    val e = s.error ?: return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth().testTag("join_error")) {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(e), color = MaterialTheme.colorScheme.onErrorContainer)
            // a wrong or old code will not become right by sending it again
            if (e in setOf(R.string.jn_err_offline, R.string.jn_err_server)) TextButton(onClick = onRetry, modifier = Modifier.testTag("join_retry")) { Text(stringResource(R.string.jn_retry)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeEntry(big: Boolean, busy: Boolean, prefix: String, button: Int, onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var scanProblem by remember { mutableStateOf(false) }
    val scan = {
        scope.launch {
            scanProblem = false
            try {
                val raw = com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(ctx).startScan().await().rawValue.orEmpty()
                if (raw.startsWith("smartfamily:")) { code = raw.substringAfterLast(':'); onCode(raw) } else if (raw.isNotBlank()) scanProblem = true
            } catch (e: com.google.mlkit.common.MlKitException) {
                if (e.errorCode != com.google.mlkit.common.MlKitException.CODE_SCANNER_CANCELLED) scanProblem = true
            } catch (_: java.util.concurrent.CancellationException) { } catch (_: Exception) { scanProblem = true }
        }
        Unit
    }
    Button(onClick = scan, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = if (big) 72.dp else 52.dp)) {
        Icon(Icons.Outlined.QrCodeScanner, null); Text("  " + stringResource(R.string.jn_scan), style = if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
    }
    if (scanProblem) Text(stringResource(R.string.jn_scan_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.jn_or_type), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(code, { code = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(12) }, label = { Text(stringResource(R.string.jn_code)) }, singleLine = true,
            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            modifier = Modifier.testTag("join_code"))
        OutlinedButton(onClick = { onCode(prefix + code) }, enabled = !busy && code.count { it.isLetterOrDigit() } == 8, modifier = Modifier.heightIn(min = 56.dp).testTag("join_send")) { Text(stringResource(button)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JoinPanel(child: Boolean, name: String, jvm: JoinViewModel = viewModel()) {
    val s by jvm.state.collectAsState()
    LaunchedEffect(child) { jvm.resume(child, name) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (s.stage) {
            JoinStage.DONE -> {
                Text(if (child) "🎉" else "✓", fontSize = 64.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                Text(stringResource(if (child) R.string.jn_done_child else R.string.jn_done, s.name), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                if (s.family.isNotBlank()) Text(stringResource(R.string.jn_done_family, s.family), style = MaterialTheme.typography.bodyLarge, color = muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                StepList(s)
                Button(onClick = { jvm.enter() }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("join_enter")) { Text(stringResource(R.string.jn_start), style = MaterialTheme.typography.titleLarge) }
            }
            JoinStage.WAITING -> {
                Text(stringResource(R.string.jn_wait_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.jn_wait_body, s.family), style = MaterialTheme.typography.bodyLarge, color = muted)
                StepList(s); Problem(s) { jvm.retry() }
                Text(stringResource(R.string.jn_wait_close), style = MaterialTheme.typography.bodyMedium, color = muted)
                TextButton(onClick = { jvm.newCode() }) { Text(stringResource(R.string.jn_other_code)) }
            }
            JoinStage.DECLINED -> {
                Text(stringResource(R.string.jn_declined_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.jn_declined_body, s.family), style = MaterialTheme.typography.bodyLarge, color = muted)
                Button(onClick = { jvm.newCode() }) { Text(stringResource(R.string.jn_other_code)) }
            }
            JoinStage.CONFIRM_EMAIL -> {
                Text(stringResource(R.string.jn_mail_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.jn_mail_body, s.email), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.jn_mail_spam), style = MaterialTheme.typography.bodyMedium, color = muted)
                StepList(s)
                s.note?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("join_note")) }
                Problem(s) { jvm.retry() }
                Button(onClick = { jvm.checkEmail() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth().testTag("join_confirmed")) { Text(stringResource(R.string.jn_mail_done)) }
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(s.resendAt) { while (now < s.resendAt) { delay(1000); now = System.currentTimeMillis() } }
                val left = ((s.resendAt - now) / 1000).toInt()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { jvm.resend() }, enabled = !s.busy && left <= 0) { Text(if (left > 0) stringResource(R.string.jn_resend_in, left) else stringResource(R.string.jn_resend)) }
                    TextButton(onClick = { jvm.editEmail() }, enabled = !s.busy) { Text(stringResource(R.string.jn_mail_wrong)) }
                }
                // coming back from the mail app: look by itself
                val life = LocalLifecycleOwner.current
                LaunchedEffect(Unit) {
                    var first = true
                    life.repeatOnLifecycle(Lifecycle.State.RESUMED) { if (!first && jvm.canCheckEmail) jvm.checkEmail(); first = false }
                }
            }
            JoinStage.CODE -> {
                Text(stringResource(R.string.jn_code_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.onb_join_code), style = MaterialTheme.typography.bodyLarge, color = muted)
                CodeEntry(false, s.busy, JoinViewModel.JOIN_QR, R.string.join_send) { jvm.sendCode(it) }
                StepList(s); Problem(s) { jvm.retry() }
            }
            JoinStage.FORM -> if (child) {
                Text(stringResource(R.string.jn_child_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.jn_child_body), style = MaterialTheme.typography.bodyLarge)
                if (s.step < 1) CodeEntry(true, s.busy, JoinViewModel.CHILD_QR, R.string.jn_connect) { jvm.connectChild(it) }
                StepList(s); Problem(s) { jvm.retry() }
            } else {
                var email by rememberSaveable { mutableStateOf("") }
                var pass by remember { mutableStateOf("") }
                var fresh by rememberSaveable { mutableStateOf(true) }
                LaunchedEffect(s.email) { if (email.isBlank()) email = s.email }
                Text(stringResource(R.string.onb_join_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.onb_join_account), style = MaterialTheme.typography.bodyLarge, color = muted)
                ChoiceIn(null, listOf("new" to stringResource(R.string.jn_new_account), "old" to stringResource(R.string.jn_have_account)), if (fresh) "new" else "old") { fresh = it == "new" }
                OutlinedTextField(email, { email = it.trim() }, label = { Text(stringResource(R.string.cloud_email)) }, singleLine = true, enabled = !s.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth().testTag("join_email"))
                OutlinedTextField(pass, { pass = it }, label = { Text(stringResource(R.string.cloud_password)) }, singleLine = true, enabled = !s.busy,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth().testTag("join_password"))
                val weak = com.rimon.smartfamily.security.PasswordRules.problem(pass, email)
                if (fresh && pass.isNotEmpty() && weak != null) Text(stringResource(weak), style = MaterialTheme.typography.bodySmall, color = muted)
                val ready = email.contains('@') && email.substringAfter('@').contains('.') && pass.length >= 6 && (!fresh || weak == null) && !s.busy
                Button(onClick = { if (fresh) jvm.signUp(email, pass) else jvm.signIn(email, pass) }, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("join_account")) {
                    Text(stringResource(if (fresh) R.string.cloud_sign_up else R.string.cloud_sign_in))
                }
                StepList(s); Problem(s) { jvm.retry() }
            }
        }
    }
}
