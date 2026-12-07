package com.yugahashimoto.andpilot.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yugahashimoto.andpilot.R
import com.yugahashimoto.andpilot.data.AndPilotDatabase
import com.yugahashimoto.andpilot.schedule.ScheduleManager
import com.yugahashimoto.andpilot.ui.chat.ChatScreen
import com.yugahashimoto.andpilot.ui.chat.ChatViewModel
import com.yugahashimoto.andpilot.ui.onboarding.PrivacyConsentScreen
import com.yugahashimoto.andpilot.ui.schedule.ScheduleScreen
import com.yugahashimoto.andpilot.ui.settings.SettingsScreen

private enum class AndPilotTab(
    val labelRes: Int,
    val icon: ImageVector,
) {
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Filled.Chat),
    SCHEDULE(R.string.nav_schedule, Icons.Default.Schedule),
    SETTINGS(R.string.nav_settings, Icons.Default.Settings),
}

@Composable
fun AndPilotApp(
    chatViewModel: ChatViewModel = viewModel(),
) {
    val context = LocalContext.current
    val preferences = chatViewModel.preferences
    val hasAcceptedPrivacy by preferences.hasAcceptedPrivacyConsentFlow.collectAsState()

    if (!hasAcceptedPrivacy) {
        PrivacyConsentScreen(
            onAccepted = { preferences.hasAcceptedPrivacyConsent = true },
        )
        return
    }

    val dao = remember(context) { AndPilotDatabase.getInstance(context).dao() }
    val scheduleManager = remember(context) { ScheduleManager(context) }
    var currentTab by rememberSaveable { mutableStateOf(AndPilotTab.CHAT) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                AndPilotTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = stringResource(tab.labelRes),
                            )
                        },
                        label = { Text(text = stringResource(tab.labelRes)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                AndPilotTab.CHAT -> ChatScreen(viewModel = chatViewModel)
                AndPilotTab.SCHEDULE -> ScheduleScreen(
                    dao = dao,
                    scheduleManager = scheduleManager,
                )
                AndPilotTab.SETTINGS -> SettingsScreen(preferences = preferences)
            }
        }
    }
}
