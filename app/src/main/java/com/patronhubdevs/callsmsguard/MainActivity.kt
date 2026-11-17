package com.patronhubdevs.callsmsguard

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.patronhubdevs.callsmsguard.ui.GuardApp
import com.patronhubdevs.callsmsguard.ui.LaunchRequest
import com.patronhubdevs.callsmsguard.ui.logic.parseComposeUri
import com.patronhubdevs.callsmsguard.ui.screens.ConfirmDialog
import com.patronhubdevs.callsmsguard.ui.theme.GuardTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Text handed to us by other apps is capped so a hostile or accidental huge share cannot freeze the UI. */
private const val MAX_SHARED_CHARS = 20_000

class MainActivity : ComponentActivity() {
    private var request by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Secure by default from the very first frame; GuardApp relaxes it only if the user opted out.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState == null) request = parse(intent)
        val container = (application as GuardApplication).container
        setContent {
            GuardTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Gate(container) { GuardApp(request) { request = null } }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parse(intent)?.let { request = it }
    }

    private fun parse(intent: Intent?): LaunchRequest? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { LaunchRequest.ScanText(it.take(MAX_SHARED_CHARS)) }
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> parseComposeUri(intent.dataString)?.let {
                LaunchRequest.Compose(
                    it.numbers.take(20),
                    (intent.getStringExtra("sms_body") ?: it.body)?.take(MAX_SHARED_CHARS),
                    (intent.getStringExtra("subject") ?: it.subject)?.take(200),
                )
            }
            else -> null
        }
    }
}

private sealed interface DbState {
    data object Loading : DbState
    data object Ready : DbState
    data class Locked(val message: String) : DbState
}

/** Opens the encrypted database before any screen is shown; offers an explicit reset if the key is gone. */
@Composable
private fun Gate(container: com.patronhubdevs.callsmsguard.di.AppContainer, content: @Composable () -> Unit) {
    var state by remember { mutableStateOf<DbState>(DbState.Loading) }
    var confirmReset by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(attempt) {
        state = DbState.Loading
        val problem = withContext(Dispatchers.IO) { container.checkDatabase() }
        state = if (problem == null) DbState.Ready else DbState.Locked(problem)
    }
    when (val s = state) {
        DbState.Loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
        }
        DbState.Ready -> content()
        is DbState.Locked -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            Text("Your protected data cannot be opened", style = MaterialTheme.typography.headlineSmall)
            Text(s.message, style = MaterialTheme.typography.bodyMedium)
            Text("Nothing is sent anywhere. You can try again, or start fresh (this deletes the unreadable local data; you can then restore an encrypted backup from Settings).", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { attempt++ }) { Text("Try again") }
            Button(onClick = { confirmReset = true }) { Text("Delete unreadable data and start fresh") }
            if (confirmReset) ConfirmDialog(
                "Start fresh?", "This permanently deletes the local database, its key and your settings.", "Delete and start fresh",
                onConfirm = {
                    confirmReset = false
                    scope.launch { withContext(Dispatchers.IO) { container.resetLocalData() }; attempt++ }
                }, onDismiss = { confirmReset = false },
            )
        }
    }
}
