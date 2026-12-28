package xyz.mulegraph.shield.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Overview", Icons.Rounded.Shield),
    CONNECTIONS("Connections", Icons.Rounded.Hub),
    RECOVER("Recover", Icons.AutoMirrored.Rounded.AltRoute),
    ACTIVITY("Activity", Icons.Rounded.History),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

/** Where the user is, and a what-if handed to the simulator from another screen ("Try what you could do"). */
class Nav(tab: MutableState<Tab>) {
    var tab by tab
    var page by mutableIntStateOf(0)
    var seed by mutableStateOf<WhatIf?>(null)

    fun recover(p: Int) { page = p; tab = Tab.RECOVER }
    fun simulate(w: WhatIf) { seed = w; recover(0) }
}

@Composable
fun AppRoot(repo: Repo, openIndicator: MutableState<String?>) {
    val s by repo.state.collectAsStateWithLifecycle()
    when {
        !s.loaded -> Box(Modifier.fillMaxSize())
        !s.profile.onboarded -> Onboarding(repo, s)
        else -> Shell(repo, s, openIndicator)
    }
}

@Composable
private fun Shell(repo: Repo, s: AppState, openIndicator: MutableState<String?>) {
    val tabState = rememberSaveable { mutableStateOf(Tab.HOME) }
    val nav = remember { Nav(tabState) }
    val detail = openIndicator.value
    if (detail != null) {
        BackHandler { openIndicator.value = null }
        IndicatorScreen(repo, s, detail, onBack = { openIndicator.value = null }, simulate = { openIndicator.value = null; nav.simulate(it) })
    } else {
        BackHandler(enabled = nav.tab != Tab.HOME) { nav.tab = Tab.HOME }
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(selected = nav.tab == t, onClick = { nav.tab = t }, icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label, maxLines = 1) })
                    }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                val open: (String) -> Unit = { openIndicator.value = it }
                when (nav.tab) {
                    Tab.HOME -> HomeScreen(repo, s, open = open, goSettings = { nav.tab = Tab.SETTINGS }, nav = nav)
                    Tab.CONNECTIONS -> ConnectionsScreen(repo, s, open = open, nav = nav)
                    Tab.RECOVER -> RecoverScreen(repo, s, nav, open = open)
                    Tab.ACTIVITY -> ActivityScreen(s, open = open)
                    Tab.SETTINGS -> SettingsScreen(repo, s)
                }
            }
        }
    }
}
