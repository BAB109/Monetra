package com.expenseflow.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseFlowRouteTest {

    @Test
    fun `top level destinations have unique non-blank routes`() {
        val routes = ExpenseFlowRoute.topLevelDestinations.map { it.route }
        assertTrue(routes.all { it.isNotBlank() })
        assertEquals(routes.size, routes.toSet().size)
        assertEquals(
            listOf(
                ExpenseFlowRoute.Dashboard,
                ExpenseFlowRoute.Expenses,
                ExpenseFlowRoute.Untracked,
                ExpenseFlowRoute.SecurityOverview,
            ),
            ExpenseFlowRoute.topLevelDestinations,
        )
        assertEquals("expense_form", ExpenseFlowRoute.ExpenseForm.createRoute())
        assertEquals("expense_form?expenseId=abc", ExpenseFlowRoute.ExpenseForm.createRoute("abc"))
    }
}
