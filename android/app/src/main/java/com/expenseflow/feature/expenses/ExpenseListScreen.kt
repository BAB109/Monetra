package com.expenseflow.feature.expenses

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.expenseflow.core.common.MoneyUtils
import com.expenseflow.core.ui.theme.ExpenseFlowSpacing
import com.expenseflow.domain.repository.ExpenseSortOrder

@Composable
fun ExpenseListScreen(
    onAddExpense: () -> Unit,
    onEditExpense: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExpenseListViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var sortMenuExpanded by remember { mutableStateOf(false) }

    if (state.pendingDeleteExpenseId != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text("Delete expense?") },
            text = { Text("This expense will be removed from your active list.") },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDelete) {
                    Text("Cancel")
                }
            },
        )
    }

    Scaffold(
        modifier = modifier,
        floatingActionButton = {
            FloatingActionButton(onClick = onAddExpense) {
                Icon(imageVector = Icons.Outlined.Add, contentDescription = "Add expense")
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = ExpenseFlowSpacing.md, vertical = ExpenseFlowSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Expenses",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Box {
                    IconButton(onClick = { sortMenuExpanded = true }) {
                        Icon(imageVector = Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort expenses")
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        SortMenuOption("Newest first", ExpenseSortOrder.NEWEST, state.filter.sortOrder) {
                            viewModel.onSortOrderSelected(it)
                            sortMenuExpanded = false
                        }
                        SortMenuOption("Oldest first", ExpenseSortOrder.OLDEST, state.filter.sortOrder) {
                            viewModel.onSortOrderSelected(it)
                            sortMenuExpanded = false
                        }
                        SortMenuOption("Highest amount", ExpenseSortOrder.AMOUNT_DESC, state.filter.sortOrder) {
                            viewModel.onSortOrderSelected(it)
                            sortMenuExpanded = false
                        }
                        SortMenuOption("Lowest amount", ExpenseSortOrder.AMOUNT_ASC, state.filter.sortOrder) {
                            viewModel.onSortOrderSelected(it)
                            sortMenuExpanded = false
                        }
                    }
                }
            }

            OutlinedTextField(
                value = state.filter.searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                placeholder = { Text("Search by title or merchant") },
                leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
            ) {
                FilterChip(
                    selected = state.filter.selectedMonth == null,
                    onClick = { viewModel.onMonthFilterSelected(null) },
                    label = { Text("All Months") },
                )
                FilterChip(
                    selected = state.filter.selectedMonth == state.currentMonth,
                    onClick = { viewModel.onMonthFilterSelected(state.currentMonth) },
                    label = { Text("This Month (${state.currentMonth})") },
                )
                FilterChip(
                    selected = state.filter.selectedCategoryId == null,
                    onClick = { viewModel.onCategoryFilterSelected(null) },
                    label = { Text("All Categories") },
                )
                state.categories.forEach { cat ->
                    FilterChip(
                        selected = state.filter.selectedCategoryId == cat.id,
                        onClick = { viewModel.onCategoryFilterSelected(cat.id) },
                        label = { Text(cat.name) },
                    )
                }
            }

            when {
                state.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                state.errorMessage != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = state.errorMessage!!,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                state.items.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No matching expenses found.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = ExpenseFlowSpacing.xl * 2),
                        verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
                    ) {
                        items(state.items, key = { it.expense.id }) { item ->
                            ExpenseListItemCard(
                                item = item,
                                onClick = { onEditExpense(item.expense.id) },
                                onDelete = { viewModel.requestDelete(item.expense.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SortMenuOption(
    label: String,
    value: ExpenseSortOrder,
    current: ExpenseSortOrder,
    onSelect: (ExpenseSortOrder) -> Unit,
) {
    DropdownMenuItem(
        text = { Text(if (value == current) "$label (Active)" else label) },
        onClick = { onSelect(value) },
    )
}

@Composable
private fun ExpenseListItemCard(
    item: ExpenseListItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(ExpenseFlowSpacing.md),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.xs),
            ) {
                Text(
                    text = item.expense.title,
                    style = MaterialTheme.typography.titleMedium,
                )
                val subtitle = buildString {
                    append(item.categoryName)
                    append(" • ")
                    append(item.expense.expenseDate)
                    if (!item.expense.merchant.isNullOrBlank()) {
                        append(" • ")
                        append(item.expense.merchant)
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = MoneyUtils.formatCents(item.expense.amountCents),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete expense",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
