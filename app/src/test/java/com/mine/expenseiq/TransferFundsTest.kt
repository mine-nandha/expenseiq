package com.mine.expenseiq

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mine.expenseiq.data.local.AppDatabase
import com.mine.expenseiq.data.model.Account
import com.mine.expenseiq.data.repository.ExpenseRepository
import com.mine.expenseiq.data.repository.TransferResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TransferFundsTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: ExpenseRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ExpenseRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `transfer moves money and writes both ledger entries`() = runTest {
        val fromId = repository.insertAccount(
            Account(name = "Cash", type = "CASH", balance = 1_000.0, color = "#4CAF50")
        )
        val toId = repository.insertAccount(
            Account(name = "Bank", type = "BANK", balance = 500.0, color = "#2196F3")
        )

        val result = repository.transferFunds(fromId, toId, 250.0)

        assertTrue(result is TransferResult.Success)
        assertEquals(750.0, repository.getAccountById(fromId)!!.balance, 0.001)
        assertEquals(750.0, repository.getAccountById(toId)!!.balance, 0.001)

        val transfers = repository.allTransactions.first().filter { it.tags == "Transfer" }
        assertEquals(2, transfers.size)
        assertEquals(1, transfers.count { it.type == "EXPENSE" })
        assertEquals(1, transfers.count { it.type == "INCOME" })
    }

    @Test
    fun `transfer rejects insufficient balance without changing data`() = runTest {
        val fromId = repository.insertAccount(
            Account(name = "Cash", type = "CASH", balance = 100.0, color = "#4CAF50")
        )
        val toId = repository.insertAccount(
            Account(name = "Bank", type = "BANK", balance = 500.0, color = "#2196F3")
        )

        val result = repository.transferFunds(fromId, toId, 150.0)

        assertTrue(result is TransferResult.Failure)
        assertEquals(100.0, repository.getAccountById(fromId)!!.balance, 0.001)
        assertEquals(500.0, repository.getAccountById(toId)!!.balance, 0.001)
        assertTrue(repository.allTransactions.first().none { it.tags == "Transfer" })
    }

    @Test
    fun `transfer rejects the same account on both sides`() = runTest {
        val accountId = repository.insertAccount(
            Account(name = "Cash", type = "CASH", balance = 1_000.0, color = "#4CAF50")
        )

        val result = repository.transferFunds(accountId, accountId, 100.0)

        assertTrue(result is TransferResult.Failure)
        assertEquals(1_000.0, repository.getAccountById(accountId)!!.balance, 0.001)
        assertTrue(repository.allTransactions.first().none { it.tags == "Transfer" })
    }
}
