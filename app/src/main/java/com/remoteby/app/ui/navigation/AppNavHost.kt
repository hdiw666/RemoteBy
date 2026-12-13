package com.remoteby.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.ui.screens.HomeScreen
import com.remoteby.app.ui.screens.RdpRoute
import com.remoteby.app.ui.screens.SettingsScreen
import com.remoteby.app.ui.screens.SshRoute
import com.remoteby.app.ui.screens.StreamRoute
import com.remoteby.app.ui.screens.VncRoute

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings?fromHome={fromHome}&section={section}"
    const val VNC = "vnc/{id}"
    const val SSH = "ssh/{id}"
    const val RDP = "rdp/{id}"
    const val STREAM = "stream/{id}"

    /** 功能页快捷设置：section 指定打开设置页时定位到哪个功能栏（general/vnc/ssh/rdp/stream）。 */
    fun settings(fromHome: Boolean, section: String = "general") = "settings?fromHome=$fromHome&section=$section"
    fun vnc(id: String) = "vnc/$id"
    fun ssh(id: String) = "ssh/$id"
    fun rdp(id: String) = "rdp/$id"
    fun stream(id: String) = "stream/$id"
}

@Composable
fun AppNavHost(repository: ConnectionRepository) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                repository = repository,
                onOpenVnc = { id -> navController.navigate(Routes.vnc(id)) },
                onOpenSsh = { id -> navController.navigate(Routes.ssh(id)) },
                onOpenRdp = { id -> navController.navigate(Routes.rdp(id)) },
                onOpenStream = { id -> navController.navigate(Routes.stream(id)) },
                onSettings = { navController.navigate(Routes.settings(true)) }
            )
        }

        composable(
            route = Routes.SETTINGS,
            arguments = listOf(
                navArgument("fromHome") { type = NavType.BoolType; defaultValue = false },
                navArgument("section") { type = NavType.StringType; defaultValue = "general" }
            )
        ) { entry ->
            val fromHome = entry.arguments?.getBoolean("fromHome") ?: false
            val section = entry.arguments?.getString("section") ?: "general"
            SettingsScreen(
                repository = repository,
                initialSection = section,
                onBack = { navController.popBackStack() },
                // 从主菜单进入时显示底部导航切换按钮、去掉返回箭头；从会话页进入时保留返回箭头
                onHome = if (fromHome) ({ navController.popBackStack(Routes.HOME, false) }) else null
            )
        }

        composable(
            route = Routes.VNC,
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            VncRoute(
                repository = repository,
                profileId = id,
                onBack = { navController.popBackStack() },
                onSettings = { navController.navigate(Routes.settings(false, "vnc")) }
            )
        }

        composable(
            route = Routes.SSH,
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            SshRoute(
                repository = repository,
                profileId = id,
                onBack = { navController.popBackStack() },
                onSettings = { navController.navigate(Routes.settings(false, "ssh")) }
            )
        }

        composable(
            route = Routes.RDP,
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            RdpRoute(
                repository = repository,
                profileId = id,
                onBack = { navController.popBackStack() },
                onSettings = { navController.navigate(Routes.settings(false, "rdp")) }
            )
        }

        composable(
            route = Routes.STREAM,
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            StreamRoute(
                profileId = id,
                repository = repository,
                onBack = { navController.popBackStack() },
                onSettings = { navController.navigate(Routes.settings(false, "stream")) }
            )
        }
    }
}
