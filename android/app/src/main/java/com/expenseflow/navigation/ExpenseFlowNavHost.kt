package com.expenseflow.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.expenseflow.feature.dashboard.DashboardScreen
import com.expenseflow.feature.expenses.AddEditExpenseScreen
import com.expenseflow.feature.expenses.ExpenseListScreen
import com.expenseflow.feature.pending.UntrackedTransactionsScreen
import com.expenseflow.feature.settings.NotificationSettingsScreen
import com.expenseflow.feature.settings.SecurityOverviewScreen
import kotlinx.coroutines.launch

@Composable
fun ExpenseFlowAppShell(
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = ExpenseFlowRoute.topLevelDestinations.any { it.route == currentRoute }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    ExpenseFlowRoute.topLevelDestinations.forEach { destination ->
                        val selected = currentRoute == destination.route
                        val icon = when (destination) {
                            ExpenseFlowRoute.Dashboard -> Icons.Outlined.Home
                            ExpenseFlowRoute.Expenses -> Icons.AutoMirrored.Outlined.ReceiptLong
                            ExpenseFlowRoute.Untracked -> Icons.Outlined.Inbox
                            ExpenseFlowRoute.SecurityOverview -> Icons.Outlined.Security
                            ExpenseFlowRoute.NotificationSettings,
                            ExpenseFlowRoute.ExpenseForm -> Icons.AutoMirrored.Outlined.ReceiptLong
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(imageVector = icon, contentDescription = destination.title) },
                            label = { Text(text = destination.title) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        ExpenseFlowNavHost(
            navController = navController,
            onShowMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            modifier = Modifier.padding(innerPadding),
        )
    }
}

@Composable
fun ExpenseFlowNavHost(
    navController: NavHostController,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = ExpenseFlowRoute.Dashboard.route,
        modifier = modifier,
    ) {
        composable(ExpenseFlowRoute.Dashboard.route) {
            DashboardScreen(
                onAddExpense = {
                    navController.navigate(ExpenseFlowRoute.ExpenseForm.createRoute())
                },
                onEditExpense = { id ->
                    navController.navigate(ExpenseFlowRoute.ExpenseForm.createRoute(id))
                },
                onViewAllExpenses = {
                    navController.navigate(ExpenseFlowRoute.Expenses.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        }
        composable(ExpenseFlowRoute.Expenses.route) {
            ExpenseListScreen(
                onAddExpense = {
                    navController.navigate(ExpenseFlowRoute.ExpenseForm.createRoute())
                },
                onEditExpense = { id ->
                    navController.navigate(ExpenseFlowRoute.ExpenseForm.createRoute(id))
                },
            )
        }
        composable(ExpenseFlowRoute.Untracked.route) {
            UntrackedTransactionsScreen(
                onShowMessage = onShowMessage,
            )
        }
        composable(ExpenseFlowRoute.SecurityOverview.route) {
            SecurityOverviewScreen(
                onOpenNotificationSettings = {
                    navController.navigate(ExpenseFlowRoute.NotificationSettings.route) {
                        launchSingleTop = true
                    }
                },
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(ExpenseFlowRoute.NotificationSettings.route) {
            NotificationSettingsScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(
            route = ExpenseFlowRoute.ExpenseForm.route,
            arguments = listOf(
                navArgument("expenseId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) {
            AddEditExpenseScreen(
                onNavigateBack = { navController.popBackStack() },
                onCompleted = { message ->
                    navController.popBackStack()
                    onShowMessage(message)
                },
            )
        }
    }
}
