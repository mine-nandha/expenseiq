package com.mine.expenseiq.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.expenseiq.data.model.Account
import com.mine.expenseiq.data.repository.TransferResult
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay

private enum class TransferStep { COMPOSE, PICK_FROM, PICK_TO, REVIEW }

private data class TransferDraft(
    val from: Account,
    val to: Account,
    val amount: Double
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferFundsSheet(
    accounts: List<Account>,
    initialFromAccountId: Long?,
    onDismiss: () -> Unit,
    onTransfer: (
        fromAccountId: Long,
        toAccountId: Long,
        amount: Double,
        onResult: (TransferResult) -> Unit
    ) -> Unit
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var step by remember { mutableStateOf(TransferStep.COMPOSE) }
    val preferredFromId = remember(accounts, initialFromAccountId) {
        accounts.firstOrNull { it.id == initialFromAccountId }?.id ?: accounts.firstOrNull()?.id
    }
    var fromAccountId by remember { mutableStateOf(preferredFromId) }
    var toAccountId by remember {
        mutableStateOf(accounts.firstOrNull { it.id != preferredFromId }?.id)
    }
    var amountStr by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<TransferDraft?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }

    // Accounts load asynchronously in some launch paths, so repair the
    // selection if the current ids are missing or point at the same account.
    LaunchedEffect(accounts, initialFromAccountId) {
        var nextFrom = accounts.firstOrNull { it.id == fromAccountId }
        if (nextFrom == null) {
            nextFrom = accounts.firstOrNull { it.id == initialFromAccountId } ?: accounts.firstOrNull()
            fromAccountId = nextFrom?.id
        }
        if (accounts.firstOrNull { it.id == toAccountId } == null || toAccountId == nextFrom?.id) {
            toAccountId = accounts.firstOrNull { it.id != nextFrom?.id }?.id
        }
    }

    val fromAccount = accounts.firstOrNull { it.id == fromAccountId }
    val toAccount = accounts.firstOrNull { it.id == toAccountId }
    val amount = amountStr.toDoubleOrNull()

    val amountError = when {
        amountStr.isNotBlank() && amount == null -> "Enter a valid amount."
        amount != null && amount <= 0.0 -> "Amount must be greater than zero."
        amount != null && fromAccount != null && amount > fromAccount.balance ->
            "Amount exceeds the available balance."
        else -> null
    }

    val canContinue = fromAccount != null &&
        toAccount != null &&
        fromAccount.id != toAccount.id &&
        amount != null &&
        amount > 0.0 &&
        amount <= fromAccount.balance

    val header = when (step) {
        TransferStep.COMPOSE -> "Transfer funds" to "Move money between your accounts"
        TransferStep.PICK_FROM -> "Choose source" to "Money leaves this account"
        TransferStep.PICK_TO -> "Choose destination" to "Money arrives here"
        TransferStep.REVIEW -> "Review transfer" to "Check the details before confirming"
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .imePadding()
                .testTag("transfer_funds_sheet")
        ) {
            TransferHeader(
                title = header.first,
                subtitle = header.second,
                showBack = step != TransferStep.COMPOSE,
                canDismiss = !isSubmitting,
                onBack = {
                    submitError = null
                    step = TransferStep.COMPOSE
                },
                onDismiss = onDismiss
            )

            when (step) {
                TransferStep.COMPOSE -> {
                    if (accounts.size < 2) {
                        TransferEmptyState(
                            modifier = Modifier.weight(1f),
                            onDismiss = onDismiss
                        )
                    } else {
                        ComposeTransferStep(
                            modifier = Modifier.weight(1f),
                            fromAccount = fromAccount,
                            toAccount = toAccount,
                            amountStr = amountStr,
                            amountError = amountError,
                            canContinue = canContinue,
                            amount = amount,
                            onFromClick = {
                                keyboardController?.hide()
                                searchQuery = ""
                                step = TransferStep.PICK_FROM
                            },
                            onToClick = {
                                keyboardController?.hide()
                                searchQuery = ""
                                step = TransferStep.PICK_TO
                            },
                            onSwap = {
                                val previousFrom = fromAccountId
                                fromAccountId = toAccountId
                                toAccountId = previousFrom
                                submitError = null
                            },
                            onAmountChange = {
                                amountStr = sanitizeAmount(it)
                                submitError = null
                            },
                            onUseMax = {
                                fromAccount?.let { amountStr = formatAmountInput(it.balance) }
                            },
                            onReview = {
                                if (fromAccount != null && toAccount != null && amount != null) {
                                    draft = TransferDraft(fromAccount, toAccount, amount)
                                    submitError = null
                                    keyboardController?.hide()
                                    step = TransferStep.REVIEW
                                }
                            }
                        )
                    }
                }

                TransferStep.PICK_FROM, TransferStep.PICK_TO -> {
                    val pickingFrom = step == TransferStep.PICK_FROM
                    AccountPickerStep(
                        modifier = Modifier.weight(1f),
                        sideLabel = if (pickingFrom) "source" else "destination",
                        accounts = accounts,
                        selectedId = if (pickingFrom) fromAccountId else toAccountId,
                        unavailableId = if (pickingFrom) toAccountId else fromAccountId,
                        unavailableLabel = if (pickingFrom) "destination" else "source",
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSelect = { selected ->
                            if (pickingFrom) {
                                fromAccountId = selected.id
                                if (toAccountId == selected.id) {
                                    toAccountId = accounts.firstOrNull { it.id != selected.id }?.id
                                }
                            } else {
                                toAccountId = selected.id
                                if (fromAccountId == selected.id) {
                                    fromAccountId = accounts.firstOrNull { it.id != selected.id }?.id
                                }
                            }
                            submitError = null
                            step = TransferStep.COMPOSE
                        }
                    )
                }

                TransferStep.REVIEW -> {
                    val reviewDraft = draft
                    if (reviewDraft == null) {
                        LaunchedEffect(Unit) { step = TransferStep.COMPOSE }
                    } else {
                        ReviewTransferStep(
                            modifier = Modifier.weight(1f),
                            draft = reviewDraft,
                            isSubmitting = isSubmitting,
                            error = submitError,
                            onConfirm = {
                                if (isSubmitting) return@ReviewTransferStep
                                isSubmitting = true
                                submitError = null
                                onTransfer(
                                    reviewDraft.from.id,
                                    reviewDraft.to.id,
                                    reviewDraft.amount
                                ) { result ->
                                    isSubmitting = false
                                    when (result) {
                                        is TransferResult.Success -> {
                                            Toast.makeText(
                                                context,
                                                "${formatMoney(result.amount)} moved from " +
                                                    "${result.fromName} to ${result.toName}.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onDismiss()
                                        }
                                        is TransferResult.Failure -> {
                                            submitError = result.reason
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferHeader(
    title: String,
    subtitle: String,
    showBack: Boolean,
    canDismiss: Boolean,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showBack) {
            IconButton(onClick = onBack, enabled = canDismiss) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        IconButton(onClick = onDismiss, enabled = canDismiss) {
            Icon(Icons.Default.Close, contentDescription = "Close transfer")
        }
    }
}

@Composable
private fun TransferEmptyState(
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.AccountBalanceWallet,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Two accounts needed",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Add another wallet from the Accounts screen, then come back to move money between them.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onDismiss, shape = RoundedCornerShape(14.dp)) {
            Text("Got it")
        }
    }
}

@Composable
private fun ComposeTransferStep(
    modifier: Modifier,
    fromAccount: Account?,
    toAccount: Account?,
    amountStr: String,
    amountError: String?,
    canContinue: Boolean,
    amount: Double?,
    onFromClick: () -> Unit,
    onToClick: () -> Unit,
    onSwap: () -> Unit,
    onAmountChange: (String) -> Unit,
    onUseMax: () -> Unit,
    onReview: () -> Unit
) {
    val amountFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(300)
        runCatching { amountFocusRequester.requestFocus() }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AccountSelector(
                label = "From",
                account = fromAccount,
                onClick = onFromClick
            )

            SwapAccountsRow(onSwap = onSwap)

            AccountSelector(
                label = "To",
                account = toAccount,
                onClick = onToClick
            )

            AmountSection(
                amountStr = amountStr,
                amountError = amountError,
                fromAccount = fromAccount,
                focusRequester = amountFocusRequester,
                onAmountChange = onAmountChange,
                onUseMax = onUseMax
            )

            if (canContinue && fromAccount != null && toAccount != null && amount != null) {
                TransferPreview(
                    from = fromAccount,
                    to = toAccount,
                    amount = amount
                )
            }
        }

        TransferBottomBar(
            label = "Review transfer",
            enabled = canContinue,
            loading = false,
            supportingText = if (canContinue && fromAccount != null && toAccount != null && amount != null) {
                "${formatMoney(amount)} from ${fromAccount.name} to ${toAccount.name}"
            } else {
                null
            },
            onClick = onReview
        )
    }
}

@Composable
private fun AccountSelector(
    label: String,
    account: Account?,
    onClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(20.dp)
                )
                .clickable(onClick = onClick)
                .padding(14.dp)
                .testTag("transfer_${label.lowercase()}_selector"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AccountAvatar(account = account)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.name ?: "Select account",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = account?.let {
                        "${accountTypeLabel(it.type)} · ${formatMoney(it.balance)}"
                    } ?: "Tap to choose",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SwapAccountsRow(onSwap: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant
        )
        Spacer(Modifier.width(10.dp))
        FilledTonalIconButton(
            onClick = onSwap,
            modifier = Modifier
                .size(40.dp)
                .testTag("transfer_swap_button"),
            shape = CircleShape
        ) {
            Icon(
                imageVector = Icons.Default.SwapVert,
                contentDescription = "Swap accounts",
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

@Composable
private fun AmountSection(
    amountStr: String,
    amountError: String?,
    fromAccount: Account?,
    focusRequester: FocusRequester,
    onAmountChange: (String) -> Unit,
    onUseMax: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Amount",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            if (fromAccount != null && fromAccount.balance > 0) {
                TextButton(
                    onClick = onUseMax,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = "Use max",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        OutlinedTextField(
            value = amountStr,
            onValueChange = onAmountChange,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .testTag("transfer_amount_input"),
            textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            leadingIcon = {
                Text(
                    text = "₹",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            placeholder = {
                Text(
                    text = "0",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            },
            singleLine = true,
            isError = amountError != null,
            supportingText = {
                Text(
                    text = amountError ?: fromAccount?.let {
                        "Available ${formatMoney(it.balance)}"
                    } ?: "Choose a source account",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (amountError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }),
            shape = RoundedCornerShape(16.dp)
        )
    }
}

@Composable
private fun TransferPreview(
    from: Account,
    to: Account,
    amount: Double
) {
    val fromAfter = from.balance - amount
    val toAfter = to.balance + amount

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "After transfer",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BalanceAfterColumn(
                    name = from.name,
                    balance = fromAfter,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                BalanceAfterColumn(
                    name = to.name,
                    balance = toAfter,
                    modifier = Modifier.weight(1f),
                    alignEnd = true
                )
            }
        }
    }
}

@Composable
private fun BalanceAfterColumn(
    name: String,
    balance: Double,
    modifier: Modifier,
    alignEnd: Boolean = false
) {
    Column(
        modifier = modifier,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = formatMoney(balance),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun AccountPickerStep(
    modifier: Modifier,
    sideLabel: String,
    accounts: List<Account>,
    selectedId: Long?,
    unavailableId: Long?,
    unavailableLabel: String,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelect: (Account) -> Unit
) {
    val filtered = remember(accounts, query) {
        accounts.filter { account ->
            query.isBlank() ||
                account.name.contains(query, ignoreCase = true) ||
                accountTypeLabel(account.type).contains(query, ignoreCase = true)
        }
    }

    val grouped = remember(filtered) {
        filtered.groupBy { it.type.uppercase() }
    }

    val orderedTypes = remember(grouped) {
        val known = listOf("BANK", "CREDIT_CARD", "CASH", "WALLET")
        known.filter { grouped.containsKey(it) } + grouped.keys.filter { it !in known }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("transfer_account_search"),
            placeholder = { Text("Search $sideLabel accounts") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
        )

        Spacer(Modifier.height(8.dp))

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.SearchOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "No accounts match",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Try a different name or account type.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                orderedTypes.forEach { type ->
                    val group = grouped[type] ?: return@forEach
                    item(key = "header_$type") {
                        Text(
                            text = accountTypeLabel(type).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(group, key = { it.id }) { account ->
                        AccountPickerRow(
                            account = account,
                            selected = account.id == selectedId,
                            unavailable = account.id == unavailableId,
                            unavailableLabel = unavailableLabel,
                            onClick = { onSelect(account) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountPickerRow(
    account: Account,
    selected: Boolean,
    unavailable: Boolean,
    unavailableLabel: String,
    onClick: () -> Unit
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .clickable(enabled = !unavailable, onClick = onClick)
            .padding(12.dp)
            .testTag("transfer_account_${account.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AccountAvatar(account = account)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (unavailable) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            Text(
                text = if (unavailable) {
                    "Already selected as $unavailableLabel"
                } else {
                    "${accountTypeLabel(account.type)} · ${formatMoney(account.balance)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        when {
            selected -> Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary
            )
            unavailable -> Text(
                text = "In use",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ReviewTransferStep(
    modifier: Modifier,
    draft: TransferDraft,
    isSubmitting: Boolean,
    error: String?,
    onConfirm: () -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "You're moving",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatMoney(draft.amount),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Black
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ReviewAccountRow(label = "From", account = draft.from)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ReviewAccountRow(label = "To", account = draft.to)
                }
            }

            TransferPreview(
                from = draft.from,
                to = draft.to,
                amount = draft.amount
            )

            Text(
                text = "This will be recorded as a transfer in both accounts. It can't be undone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (error != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(
                        text = error,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        TransferBottomBar(
            label = "Confirm transfer",
            enabled = !isSubmitting,
            loading = isSubmitting,
            supportingText = "${formatMoney(draft.amount)} from ${draft.from.name} to ${draft.to.name}",
            onClick = onConfirm
        )
    }
}

@Composable
private fun ReviewAccountRow(
    label: String,
    account: Account
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AccountAvatar(account = account, size = 40.dp)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = account.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = formatMoney(account.balance),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TransferBottomBar(
    label: String,
    enabled: Boolean,
    loading: Boolean,
    supportingText: String?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = onClick,
                enabled = enabled && !loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("transfer_submit_button"),
                shape = RoundedCornerShape(16.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(text = label, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun AccountAvatar(
    account: Account?,
    size: Dp = 44.dp
) {
    val accent = if (account != null) {
        accountAccent(account)
    } else {
        MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = accountTypeIcon(account?.type),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

@Composable
private fun accountAccent(account: Account): Color {
    val fallback = MaterialTheme.colorScheme.primary
    return remember(account.color, fallback) {
        runCatching { Color(android.graphics.Color.parseColor(account.color)) }
            .getOrDefault(fallback)
    }
}

private fun accountTypeIcon(type: String?): ImageVector = when (type?.uppercase()) {
    "BANK" -> Icons.Default.AccountBalance
    "CREDIT_CARD" -> Icons.Default.CreditCard
    "CASH" -> Icons.Default.Payments
    "WALLET" -> Icons.Default.Wallet
    else -> Icons.Default.AccountBalanceWallet
}

private fun accountTypeLabel(type: String): String = when (type.uppercase()) {
    "BANK" -> "Bank"
    "CREDIT_CARD" -> "Credit card"
    "CASH" -> "Cash"
    "WALLET" -> "Wallet"
    else -> type
}

private fun sanitizeAmount(input: String): String {
    val cleaned = input.filter { it.isDigit() || it == '.' }
    if (cleaned.isEmpty()) return ""
    if (cleaned == ".") return "0."

    val firstDot = cleaned.indexOf('.')
    if (firstDot == -1) return cleaned.take(9)

    val whole = cleaned.substring(0, firstDot).take(9)
    val decimals = cleaned.substring(firstDot + 1).filter { it.isDigit() }.take(2)
    return if (decimals.isEmpty() && cleaned.endsWith(".")) {
        "$whole."
    } else {
        "$whole.$decimals"
    }
}

private fun formatAmountInput(value: Double): String {
    if (!value.isFinite() || value <= 0.0) return ""
    val rounded = (value * 100.0).toLong() / 100.0
    return if (rounded % 1.0 == 0.0) {
        rounded.toLong().toString()
    } else {
        String.format(Locale.US, "%.2f", rounded)
    }
}

private fun formatMoney(value: Double): String {
    val formatted = String.format(Locale.getDefault(), "%,.2f", abs(value))
    return if (value < 0) "-₹$formatted" else "₹$formatted"
}
