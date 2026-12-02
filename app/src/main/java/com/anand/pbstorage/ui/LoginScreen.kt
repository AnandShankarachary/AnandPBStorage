package com.anand.pbstorage.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anand.pbstorage.R
import com.anand.pbstorage.drive.DriveStatus
import com.anand.pbstorage.tg.AuthState
import java.util.Locale

@Composable
private fun LoginFrame(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Logo(64.dp)
            Text(stringResource(R.string.login_title), fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
            Text(stringResource(R.string.login_sub), fontSize = 15.sp, color = Pb.Muted, lineHeight = 22.sp)
            content()
        }
    }
}

@Composable
private fun Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Pb.Accent)) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }

@Composable
fun LoginScreen(vm: AppVm, auth: AuthState) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend () -> Unit) { busy = true; error = null; vm.run { try { block() } catch (e: Exception) { error = e.message } finally { busy = false } } }
    val ctx = LocalContext.current

    LoginFrame {
        when (auth) {
            AuthState.Starting, AuthState.LoggingOut -> CircularProgressIndicator(color = Pb.Accent)
            AuthState.NeedApiKey -> {
                var id by remember { mutableStateOf("") }
                var hash by remember { mutableStateOf("") }
                Text(stringResource(R.string.login_api_help), fontSize = 14.sp, color = Pb.Ink2, lineHeight = 20.sp)
                TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) }) { Text("my.telegram.org/apps") }
                OutlinedTextField(id, { id = it.filter(Char::isDigit) }, label = { Text("API ID") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(hash, { hash = it.trim() }, label = { Text("API hash") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Primary(stringResource(R.string.action_continue), enabled = id.isNotEmpty() && hash.length >= 16) { vm.tg.setApiKey(id.toInt(), hash) }
            }
            AuthState.WaitPhone -> {
                val default = if (Locale.getDefault().country == "IN") "+91 " else "+"
                var phone by remember { mutableStateOf(default) }
                OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.login_phone)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(stringResource(R.string.login_phone_hint)) })
                val digits = phone.filter(Char::isDigit)
                Primary(stringResource(R.string.action_continue), enabled = !busy && digits.length >= 8) { act { vm.tg.sendPhone("+$digits") } }
            }
            is AuthState.WaitCode -> {
                var code by remember { mutableStateOf("") }
                Text(stringResource(if (auth.viaApp) R.string.login_code_app else R.string.login_code_sms, auth.phone), fontSize = 14.sp, color = Pb.Ink2)
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, label = { Text(stringResource(R.string.login_code)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 22.sp, letterSpacing = 8.sp, fontWeight = FontWeight.SemiBold))
                Primary(stringResource(R.string.action_continue), enabled = !busy && code.length >= 5) { act { vm.tg.sendCode(code) } }
            }
            is AuthState.WaitPassword -> {
                var pw by remember { mutableStateOf("") }
                Text(stringResource(R.string.login_password_help), fontSize = 14.sp, color = Pb.Ink2)
                OutlinedTextField(pw, { pw = it }, label = { Text(stringResource(R.string.login_password)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    supportingText = { if (auth.hint.isNotEmpty()) Text(stringResource(R.string.login_password_hint, auth.hint)) })
                Primary(stringResource(R.string.action_continue), enabled = !busy && pw.isNotEmpty()) { act { vm.tg.sendPassword(pw) } }
            }
            is AuthState.Unsupported -> Text(stringResource(R.string.login_unsupported), fontSize = 14.sp, color = Pb.Red)
            AuthState.Ready -> CircularProgressIndicator(color = Pb.Accent)
        }
        if (busy) CircularProgressIndicator(Modifier.size(28.dp), color = Pb.Accent)
        error?.let { Text(it, color = Pb.Red, fontSize = 13.sp) }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.login_privacy), fontSize = 12.sp, color = Pb.Muted, lineHeight = 18.sp)
    }
}

@Composable
fun ConnectingScreen(vm: AppVm, status: DriveStatus) {
    LoginFrame {
        if (status.error != null) {
            Text(stringResource(R.string.connect_failed, status.error), color = Pb.Red, fontSize = 14.sp)
            Primary(stringResource(R.string.action_retry)) { vm.drive.start() }
        } else {
            CircularProgressIndicator(color = Pb.Accent)
            Text(stringResource(R.string.connect_finding), fontSize = 15.sp, color = Pb.Ink2)
        }
    }
}
