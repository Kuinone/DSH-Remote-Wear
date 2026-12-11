package com.kuinone.dsh.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.ui.screens.AboutScreen
import com.kuinone.dsh.wear.ui.screens.FileScreen
import com.kuinone.dsh.wear.ui.screens.FilesScreen
import com.kuinone.dsh.wear.ui.screens.LogScreen
import com.kuinone.dsh.wear.ui.screens.RenameScreen
import com.kuinone.dsh.wear.ui.screens.SessionToolsScreen
import com.kuinone.dsh.wear.ui.screens.AppearanceScreen
import com.kuinone.dsh.wear.ui.screens.BehaviourScreen
import com.kuinone.dsh.wear.ui.screens.ChatScreen
import com.kuinone.dsh.wear.ui.screens.CommandsScreen
import com.kuinone.dsh.wear.ui.screens.ConnectionScreen
import com.kuinone.dsh.wear.ui.screens.DevicePickerScreen
import com.kuinone.dsh.wear.ui.screens.HomeScreen
import com.kuinone.dsh.wear.ui.screens.InputScreen
import com.kuinone.dsh.wear.ui.screens.LoginScreen
import com.kuinone.dsh.wear.ui.screens.ManualPairScreen
import com.kuinone.dsh.wear.ui.screens.ModelsScreen
import com.kuinone.dsh.wear.ui.screens.PairingScreen
import com.kuinone.dsh.wear.ui.screens.ScanScreen
import com.kuinone.dsh.wear.ui.screens.ServerScreen
import com.kuinone.dsh.wear.ui.screens.SessionsScreen
import com.kuinone.dsh.wear.ui.screens.SettingsScreen
import com.kuinone.dsh.wear.ui.screens.WelcomeScreen

/**
 * Values a destination needs but that must not travel inside the route string.
 *
 * File paths and session titles contain slashes, percent signs and spaces; encoding them into the
 * deep link made navigation fail (and crash) on real projects, so they are handed over in memory
 * instead.
 */
object NavArgs {
    var filePath: String = ""
    var sessionTitle: String = ""
    var workspaceId: String? = null
}

object Routes {
    const val HOME = "home"
    const val WELCOME = "welcome"
    const val SERVER = "server"
    const val SCAN = "scan"
    const val MANUAL = "manual"
    const val BOOT = "boot"
    const val EXPORT = "export"
    const val LOGIN = "login"
    const val DEVICES = "devices"
    const val PAIRING = "pairing"
    const val SESSIONS = "sessions"
    const val CHAT = "chat/{sessionId}"
    const val INPUT = "input/{sessionId}"
    const val SETTINGS = "settings"
    const val APPEARANCE = "appearance"
    const val BEHAVIOUR = "behaviour"
    const val CONNECTION = "connection"
    const val MODELS = "models/{sessionId}"
    const val COMMANDS = "commands/{sessionId}"
    const val ABOUT = "about"
    const val TOOLS = "tools/{sessionId}"
    const val RENAME = "rename/{sessionId}"
    const val FILES = "files/{sessionId}"
    const val FILE = "file/{sessionId}"
    const val LOG = "log"

    fun chat(sessionId: String) = "chat/$sessionId"
    fun input(sessionId: String) = "input/$sessionId"

    fun models(sessionId: String) = "models/$sessionId"
    fun tools(sessionId: String) = "tools/$sessionId"
    fun rename(sessionId: String) = "rename/$sessionId"
    fun files(sessionId: String) = "files/$sessionId"
    fun file(sessionId: String) = "file/$sessionId"

    fun commands(sessionId: String) = "commands/$sessionId"
}

/**
 * Wear navigation stack. `SwipeDismissableNavHost` gives the platform's swipe-to-dismiss gesture,
 * which on Wear OS scales the outgoing screen down and back into the previous one.
 */
@Composable
fun AppNav(app: DshWearApp, startRoute: String? = null) {
    val nav: NavHostController = rememberSwipeDismissableNavController()
    // The device identity (X25519 keypair) is generated once, before any pairing attempt.
    LaunchedEffect(Unit) {
        runCatching { app.identityStore.ensureIdentity() }
            .onFailure { android.util.Log.e("DshWear", "identity init failed", it) }
    }
    val identity = app.identityStore.state
    // Routes carrying arguments cannot be a start destination (Navigation needs a graph node id),
    // so those are entered through a one-shot hop after the graph is up.
    val hop = startRoute?.takeIf { it.contains("/") }
    val start = if (hop != null) {
        Routes.BOOT
    } else {
        startRoute ?: if (identity.value.host == null || identity.value.credentials == null) Routes.WELCOME else Routes.HOME
    }
    SwipeDismissableNavHost(navController = nav, startDestination = start) {
        composable(Routes.BOOT) {
            LaunchedEffect(Unit) {
                hop?.let { target ->
                    nav.navigate(target) { popUpTo(Routes.BOOT) { inclusive = true } }
                }
            }
        }
        composable(Routes.EXPORT) { com.kuinone.dsh.wear.ui.screens.ExportScreen(app, nav) }
        composable(Routes.HOME) { HomeScreen(app, nav) }
        composable(Routes.WELCOME) { WelcomeScreen(app, nav) }
        composable(Routes.SERVER) { ServerScreen(app, nav) }
        composable(Routes.MANUAL) { ManualPairScreen(app, nav) }
        composable(Routes.SCAN) { ScanScreen(app, nav) }
        composable(Routes.LOGIN) { LoginScreen(app, nav) }
        composable(Routes.DEVICES) { DevicePickerScreen(app, nav) }
        composable(Routes.PAIRING) { PairingScreen(app, nav) }
        composable(Routes.SESSIONS) { SessionsScreen(app, nav) }
        composable(Routes.CHAT) { entry ->
            ChatScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.INPUT) { entry ->
            InputScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.SETTINGS) { SettingsScreen(app, nav) }
        composable(Routes.APPEARANCE) { AppearanceScreen(app, nav) }
        composable(Routes.BEHAVIOUR) { BehaviourScreen(app, nav) }
        composable(Routes.CONNECTION) { ConnectionScreen(app, nav) }
        composable(Routes.MODELS) { entry ->
            ModelsScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.COMMANDS) { entry ->
            CommandsScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.TOOLS) { entry ->
            SessionToolsScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.RENAME) { entry ->
            RenameScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.FILES) { entry ->
            FilesScreen(app, nav, entry.arguments?.getString("sessionId").orEmpty())
        }
        composable(Routes.FILE) { entry ->
            FileScreen(
                app = app,
                nav = nav,
                sessionId = entry.arguments?.getString("sessionId").orEmpty(),
                path = NavArgs.filePath,
            )
        }
        composable(Routes.LOG) { LogScreen(app, nav) }
        composable(Routes.ABOUT) { AboutScreen(app, nav) }
    }
}
