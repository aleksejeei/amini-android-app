package com.aleksejeei.amini.presentation.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.aleksejeei.amini.di.AppContainer
import com.aleksejeei.amini.presentation.auth.AuthScreen
import com.aleksejeei.amini.presentation.chat.ConversationScreen
import com.aleksejeei.amini.presentation.groups.CreateGroupScreen
import com.aleksejeei.amini.presentation.groups.GroupDetailsScreen
import com.aleksejeei.amini.presentation.home.HomeScreen
import com.aleksejeei.amini.presentation.server.ServerSetupScreen
import com.aleksejeei.amini.presentation.settings.SecurityRecoveryScreen
import com.aleksejeei.amini.presentation.settings.SettingsScreen
import com.aleksejeei.amini.presentation.users.UserSearchScreen

private object Routes {
    const val HOME = "home"
    const val USER_SEARCH = "user-search"
    const val CREATE_GROUP = "create-group"
    const val SETTINGS = "settings"
    const val SECURITY = "security"
    const val GROUP_DETAILS = "group-details/{chatId}/{title}"
    const val CONVERSATION = "conversation/{chatId}/{title}/{isGroup}?recipient={recipient}"

    fun conversation(chatId: String, recipientUserId: String?, title: String, isGroup: Boolean): String {
        val base = "conversation/${Uri.encode(chatId)}/${Uri.encode(title)}/$isGroup"
        return if (recipientUserId == null) {
            base
        } else {
            "$base?recipient=${Uri.encode(recipientUserId)}"
        }
    }

    fun groupDetails(chatId: String, title: String): String =
        "group-details/${Uri.encode(chatId)}/${Uri.encode(title)}"
}

@Composable
fun AminiRoot(container: AppContainer) {
    val serverUrl by container.authRepository.serverUrl.collectAsState()
    val account by container.authRepository.account.collectAsState()
    val currentServer = serverUrl
    val currentAccount = account

    when {
        currentServer == null -> ServerSetupScreen(container)
        currentAccount == null -> AuthScreen(container, currentServer)
        else -> {
            val navController = rememberNavController()
            NavHost(navController = navController, startDestination = Routes.HOME) {
                composable(Routes.HOME) {
                    HomeScreen(
                        container = container,
                        onOpenChat = { chatId, recipientId, title, isGroup ->
                            navController.navigate(Routes.conversation(chatId, recipientId, title, isGroup))
                        },
                        onOpenUserSearch = { navController.navigate(Routes.USER_SEARCH) },
                        onCreateGroup = { navController.navigate(Routes.CREATE_GROUP) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    )
                }
                composable(Routes.USER_SEARCH) {
                    UserSearchScreen(
                        container = container,
                        currentUserId = currentAccount.userId,
                        onBack = { navController.popBackStack() },
                        onOpenUser = { user ->
                            val chatId = container.computeDirectChatIdUseCase(currentAccount.userId, user.id)
                            navController.navigate(Routes.conversation(chatId, user.id, user.username, isGroup = false))
                        },
                    )
                }
                composable(Routes.CREATE_GROUP) {
                    CreateGroupScreen(
                        container = container,
                        currentUserId = currentAccount.userId,
                        onBack = { navController.popBackStack() },
                        onCreated = { chatId, title ->
                            navController.navigate(Routes.conversation(chatId, null, title, isGroup = true)) {
                                popUpTo(Routes.HOME)
                            }
                        },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        container = container,
                        account = currentAccount,
                        onBack = { navController.popBackStack() },
                        onOpenSecurity = { navController.navigate(Routes.SECURITY) },
                    )
                }
                composable(Routes.SECURITY) {
                    SecurityRecoveryScreen(
                        container = container,
                        account = currentAccount,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    route = Routes.GROUP_DETAILS,
                    arguments = listOf(
                        navArgument("chatId") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType },
                    ),
                ) { entry ->
                    GroupDetailsScreen(
                        container = container,
                        chatId = entry.arguments?.getString("chatId").orEmpty(),
                        title = entry.arguments?.getString("title").orEmpty().ifBlank { "Группа" },
                        currentUserId = currentAccount.userId,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    route = Routes.CONVERSATION,
                    arguments = listOf(
                        navArgument("chatId") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType },
                        navArgument("isGroup") { type = NavType.BoolType },
                        navArgument("recipient") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { entry ->
                    val chatId = entry.arguments?.getString("chatId").orEmpty()
                    val title = entry.arguments?.getString("title").orEmpty().ifBlank { "Чат" }
                    val recipient = entry.arguments?.getString("recipient")?.takeIf { it.isNotBlank() }
                    val isGroup = entry.arguments?.getBoolean("isGroup") == true
                    ConversationScreen(
                        container = container,
                        chatId = chatId,
                        recipientUserId = recipient,
                        title = title,
                        isGroup = isGroup,
                        onBack = { navController.popBackStack() },
                        onOpenGroupDetails = { navController.navigate(Routes.groupDetails(chatId, title)) },
                    )
                }
            }
        }
    }
}
