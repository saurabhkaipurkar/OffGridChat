package com.saurabh.offgridchat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.saurabh.offgridchat.datastore.Preferences
import com.saurabh.offgridchat.routes.MainRoute
import com.saurabh.offgridchat.screens.BottomNavigation
import com.saurabh.offgridchat.screens.ChatDetailScreen
import com.saurabh.offgridchat.screens.GroupChatScreen
import com.saurabh.offgridchat.screens.GroupInfoScreen
import com.saurabh.offgridchat.screens.SplashScreen
import com.saurabh.offgridchat.ui.components.LocalWindowBackdrop
import com.saurabh.offgridchat.ui.components.glassBackdropSource
import com.saurabh.offgridchat.ui.components.rememberGlassBackdrop

@Composable
fun MainNavigation(themePreferences: Preferences) {

    val navController = rememberNavController()

    // Recorded for dialogs and bottom sheets, which show this window blurred behind them.
    val windowBackdrop = rememberGlassBackdrop()
    CompositionLocalProvider(LocalWindowBackdrop provides windowBackdrop) {
        Box(Modifier.fillMaxSize().glassBackdropSource(windowBackdrop)) {
            NavHost(navController = navController, startDestination = MainRoute.SplashScreen.route) {
                composable(MainRoute.SplashScreen.route) {
                    SplashScreen(onCompletion = {
                        navController.navigate(MainRoute.BottomNavigation.route) {
                            popUpTo(MainRoute.SplashScreen.route) { inclusive = true }
                        }
                    })
                }
                composable(MainRoute.BottomNavigation.route) {
                    BottomNavigation(themePreferences,navController)
                }

                composable(MainRoute.ChatDetailScreen.route) {
                    val address = it.arguments?.getString("address") ?: return@composable
                    if (address.startsWith("group:")) {
                        val groupId = address.removePrefix("group:")
                        GroupChatScreen(
                            groupId = groupId,
                            onBack = { navController.popBackStack() },
                            onOpenInfo = {
                                navController.navigate(MainRoute.GroupInfoScreen.createRoute(groupId)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    } else {
                        ChatDetailScreen(address = address) { navController.popBackStack() }
                    }
                }

                composable(MainRoute.GroupInfoScreen.route) {
                    val groupId = it.arguments?.getString("groupId") ?: return@composable
                    GroupInfoScreen(
                        groupId = groupId,
                        onBack = { navController.popBackStack() },
                        // The chat behind this screen is gone too, so return to the main tabs.
                        onDeleted = { navController.popBackStack(MainRoute.BottomNavigation.route, inclusive = false) }
                    )
                }
            }
        }
    }
}
