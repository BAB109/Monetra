package com.expenseflow.navigation

sealed class ExpenseFlowRoute(val route: String, val title: String) {
    data object Dashboard : ExpenseFlowRoute("dashboard", "Dashboard")
    data object Expenses : ExpenseFlowRoute("expenses", "Expenses")
    data object Untracked : ExpenseFlowRoute("untracked", "Untracked")
    data object SecurityOverview : ExpenseFlowRoute("security_overview", "Security")
    data object NotificationSettings : ExpenseFlowRoute("notification_settings", "Monitoring")
    data object ExpenseForm : ExpenseFlowRoute("expense_form?expenseId={expenseId}", "Expense") {
        fun createRoute(expenseId: String? = null): String =
            if (expenseId.isNullOrBlank()) "expense_form" else "expense_form?expenseId=$expenseId"
    }

    companion object {
        val topLevelDestinations: List<ExpenseFlowRoute> = listOf(
            Dashboard,
            Expenses,
            Untracked,
            SecurityOverview,
        )
    }
}
