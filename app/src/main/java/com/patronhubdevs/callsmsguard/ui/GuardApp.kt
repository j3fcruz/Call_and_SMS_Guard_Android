package com.patronhubdevs.callsmsguard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.ui.screens.CallsScreen
import com.patronhubdevs.callsmsguard.ui.screens.DashboardScreen
import com.patronhubdevs.callsmsguard.ui.screens.MessagesScreen
import com.patronhubdevs.callsmsguard.ui.screens.RulesScreen
import com.patronhubdevs.callsmsguard.ui.screens.SettingsScreen

/** Something another app asked this one to do (share text to scan, or compose an SMS). */
sealed interface LaunchRequest {
    data class ScanText(val text: String) : LaunchRequest
    data class Compose(val numbers: List<String>, val body: String?, val subject: String?) : LaunchRequest
}

enum class MainTab(val label: String, val icon: ImageVector) {
    Dashboard("Dashboard", Icons.Filled.Home),
    Calls("Calls", Icons.Filled.Call),
    Messages("Messages", Icons.Filled.Email),
    Rules("Rules", Icons.Filled.Lock),
    Settings("Settings", Icons.Filled.Settings),
}

@Composable
fun GuardApp(request: LaunchRequest?, onRequestHandled: () -> Unit) {
    val main: MainViewModel = viewModel()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    // FLAG_SECURE is on from the first frame (see MainActivity); the user may switch it off in Settings.
    val settings by main.settings.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? android.app.Activity
    LaunchedEffect(settings.secureWindow) {
        activity?.window?.let { w ->
            if (settings.secureWindow) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Role state is re-read every time the app comes to the foreground, so a role revoked in
    // Android settings is noticed immediately and the dashboard stops claiming protection.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) main.refreshRoles() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(request) { if (request != null) tab = MainTab.Messages.ordinal }

    Scaffold(
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = null) },
                        // One line only: five items share the width, so a wrapped label pushed its last letter down.
                        label = { Text(t.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (MainTab.entries[tab]) {
                MainTab.Dashboard -> DashboardScreen(main, onOpenTab = { tab = it })
                MainTab.Calls -> CallsScreen(main)
                MainTab.Messages -> MessagesScreen(main, request, onRequestHandled)
                MainTab.Rules -> RulesScreen()
                MainTab.Settings -> SettingsScreen(main)
            }
        }
    }
}
