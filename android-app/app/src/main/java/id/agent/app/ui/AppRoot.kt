package id.agent.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import id.agent.app.ui.screens.ChatAgentScreen
import id.agent.app.ui.screens.McpManagerScreen
import id.agent.app.ui.screens.ProviderSettingsScreen
import id.agent.app.ui.screens.ReaLabScreen
import id.agent.app.ui.screens.SettingsScreen
import id.agent.app.ui.screens.SkillCommandScreen
import id.agent.app.ui.screens.TopBar
import id.agent.app.ui.theme.AgentTheme
import id.agent.app.ui.theme.LocalAgentPalette

/** Tujuan navigasi sederhana berbasis state (tanpa Navigation Compose). */
enum class AppScreen(val title: String, val icon: ImageVector) {
    CHAT("Chat", Icons.Rounded.SmartToy),
    PROVIDERS("Provider", Icons.Rounded.Tune),
    MCP("MCP", Icons.Rounded.Extension),
    SKILLS("Skill", Icons.Rounded.Psychology),
    REA("REA Lab", Icons.Rounded.Lock),
    SETTINGS("Setelan", Icons.Rounded.Settings)
}

/** Layar menu untuk tujuan selain Chat. */
private val MENU_SCREENS = listOf(AppScreen.PROVIDERS, AppScreen.MCP, AppScreen.SKILLS, AppScreen.REA, AppScreen.SETTINGS)

/**
 * Akar UI: tema, snackbar global, dan pergantian layar berbasis state.
 */
@Composable
fun AppRoot(vm: AppViewModel = viewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(AppScreen.CHAT) }
    val snackbar = remember { SnackbarHostState() }

    AgentTheme(themeMode = st.settings.theme) {
        LaunchedEffect(st.toast) {
            val msg = st.toast
            if (msg != null) {
                snackbar.showSnackbar(msg, withDismissAction = true, duration = androidx.compose.material3.SnackbarDuration.Short)
                vm.consumeToast()
            }
        }

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (screen) {
                AppScreen.CHAT -> MenuScaffold(
                    current = screen,
                    onSelect = { screen = it },
                    snackbar = snackbar
                ) {
                    ChatAgentScreen(vm)
                }
                AppScreen.PROVIDERS -> WithSnackbar(snackbar) {
                    ProviderSettingsScreen(vm = vm, onBack = { screen = AppScreen.CHAT })
                }
                AppScreen.MCP -> WithSnackbar(snackbar) {
                    McpManagerScreen(vm = vm, onBack = { screen = AppScreen.CHAT })
                }
                AppScreen.SKILLS -> WithSnackbar(snackbar) {
                    SkillCommandScreen(vm = vm, onBack = { screen = AppScreen.CHAT })
                }
                AppScreen.REA -> WithSnackbar(snackbar) {
                    ReaLabScreen(vm = vm, onBack = { screen = AppScreen.CHAT })
                }
                AppScreen.SETTINGS -> WithSnackbar(snackbar) {
                    SettingsScreen(vm = vm, onBack = { screen = AppScreen.CHAT })
                }
            }
        }
    }
}

/** Menumpuk SnackbarHost di atas konten layar tujuan. */
@Composable
private fun WithSnackbar(snackbar: SnackbarHostState, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        content()
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(8.dp)
        )
    }
}

/**
 * Kerangka layar Chat: konten chat penuh + bilah navigasi bawah bergaya "dock kaca"
 * untuk berpindah ke Provider, MCP, Skill, REA Lab, dan Setelan.
 */
@Composable
private fun MenuScaffold(
    current: AppScreen,
    onSelect: (AppScreen) -> Unit,
    snackbar: SnackbarHostState,
    content: @Composable () -> Unit
) {
    val p = LocalAgentPalette.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.padding(8.dp)
            )
        },
        bottomBar = {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(p.glass)
                        .border(1.dp, p.glassBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MENU_SCREENS.forEach { item ->
                        val selected = item == current
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { onSelect(item) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                item.icon, contentDescription = item.title,
                                tint = if (selected) p.accent else p.muted,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                item.title, style = MaterialTheme.typography.labelSmall,
                                color = if (selected) p.accent else p.muted,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 10.5.sp, maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            content()
        }
    }
}
