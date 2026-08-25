package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.CartItem
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class Phase27_14FinancialLedgerAndPaymentTest {

    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var dao: PharmacyDao
    private lateinit var repository: PharmacyRepository
    private lateinit var viewModel: PharmacyViewModel

    private val branchA = "BRANCH_LAGOS_MAIN"
    private val branchB = "BRANCH_ABUJA_MAIN"
    private val testUserUid = "USR_TEST_PHARMACIST_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_branch_id", branchA)
            .putString("cached_uid", testUserUid)
            .commit()

        database = PharmacyDatabase.getDatabase(context as Application)
        dao = database.pharmacyDao()
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
            dao.clearPaymentTransactions()
        }
        repository = PharmacyRepository(dao)
        viewModel = PharmacyViewModel(context as Application)
    }

    @After
    fun tearDown() {
        runBlocking {
            dao.clearAllData()
            dao.clearSyncOutbox()
            dao.clearSaleTransactions()
            dao.clearSaleLineItems()
            dao.clearSaleLineBatchAllocations()
            dao.clearPaymentTransactions()
        }
    }

    private suspend fun seedItemAndBatch(
        itemId: Int = 101,
        branchId: String = branchA,
        globalId: String = UUID.randomUUID().toString(),
        stock: Int = 50,
        price: Double = 1500.0,
        status: String = BatchStatus.ACTIVE,
        expiryDate: Long = System.currentTimeMillis() + 864000000L
    ): Pair<InventoryItem, InventoryBatch> {
        val item = InventoryItem(
            id = itemId,
            name = "Paracetamol 500mg",
            dosage = "500mg",
            stockQuantity = stock,
            minRequiredStock = 10,
            category = "Analgesics",
            price = price,
            expiryDate = expiryDate,
            batchNumber = "BATCH-$itemId-001",
            supplier = "PharmaCorp",
            unitForm = "Tablet",
            branchId = branchId,
            originatingUserUid = testUserUid,
            lastUpdated = System.currentTimeMillis()
        )
        dao.insertInventoryItem(item)

        val batch = InventoryBatch(
            id = itemId * 10,
            inventoryItemId = itemId,
            batchNumber = "BATCH-$itemId-001",
            stockQuantity = stock,
            expiryDate = expiryDate,
            dateReceived = System.currentTimeMillis(),
            supplier = "PharmaCorp",
            price = price,
            costPrice = 1000.0,
            receivedAt = System.currentTimeMillis(),
            status = status,
            branchId = branchId,
            version = 1L,
            updatedAt = System.currentTimeMillis(),
            originatingUserUid = testUserUid,
            globalId = globalId
        )
        dao.insertInventoryBatch(batch)
        return Pair(item, batch)
    }

    @Test
    fun testCheckout_upfrontPaid_createsAuthoritativeSaleAndPaymentTransaction() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 201, stock = 20, price = 2500.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 2)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 1, name = "John Doe", phoneNumber = "08012345678", branchId = branchA),
            paymentMethod = "Cash",
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )

        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()
        assertNotNull(saleTx)
        assertEquals(PaymentStatus.PAID, saleTx!!.paymentStatus)
        assertEquals(5000.0, saleTx.grandTotal, 0.001)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)
        val payment = payments[0]
        assertEquals(5000.0, payment.amount, 0.001)
        assertEquals("Cash", payment.paymentMethod)
        assertEquals("PAYMENT", payment.transactionType)
        assertEquals(branchA, payment.branchId)

        // Verify outbox record for PAYMENT
        val outboxRecords = dao.getPendingOutboxRecords()
        val paymentOutbox = outboxRecords.firstOrNull { it.entityType == "PAYMENT" }
        assertNotNull(paymentOutbox)
        assertEquals(payment.paymentGlobalId, paymentOutbox!!.entityId)
    }

    @Test
    fun testCheckout_invoice_createsPendingInvoiceWithoutInitialPayment() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 202, stock = 20, price = 3000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 1)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 2, name = "Jane Smith", phoneNumber = "08087654321", branchId = branchA),
            paymentMethod = "Bank Transfer",
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )

        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()
        assertNotNull(saleTx)
        assertEquals(PaymentStatus.PENDING_INVOICE, saleTx!!.paymentStatus)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertTrue(payments.isEmpty())
    }

    @Test
    fun testUpdateReceipt_settlesPendingInvoiceAndRecordsPayment() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 203, stock = 20, price = 4000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 1)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 3, name = "Robert Brown", phoneNumber = "08011223344", branchId = branchA),
            paymentMethod = "Cash",
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )

        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        // Add receipt tracking
        val receipt = Receipt(
            id = 1,
            customerName = "Robert Brown",
            totalAmount = 4000.0,
            imageFileName = "inv_1.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        // Mark receipt as Paid
        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))

        val updatedSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertNotNull(updatedSale)
        assertEquals(PaymentStatus.PAID, updatedSale!!.paymentStatus)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)
        assertEquals(4000.0, payments[0].amount, 0.001)
        assertEquals("PAYMENT", payments[0].transactionType)
    }

    @Test
    fun testExecutePaymentTransaction_crossBranch_rejected() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 204, branchId = branchA, stock = 20, price = 1000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 1)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 4, name = "Alice", phoneNumber = "08099887766", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        val crossBranchPayment = PaymentTransaction(
            paymentGlobalId = UUID.randomUUID().toString(),
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchB, // Mismatched branch!
            amount = 1000.0,
            originatingUserUid = testUserUid
        )

        try {
            dao.executePaymentTransaction(crossBranchPayment)
            fail("Expected cross-branch payment execution to throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("does not match sale branchId"))
        }
    }

    @Test
    fun testPaymentStatus_failClosedNormalization() {
        assertEquals(PaymentStatus.PAID, PaymentStatus.normalize("PAID"))
        assertEquals(PaymentStatus.PAID, PaymentStatus.normalize("paid"))
        assertEquals(PaymentStatus.PAID, PaymentStatus.normalize(" Paid "))
        assertEquals(PaymentStatus.PENDING_INVOICE, PaymentStatus.normalize("PENDING_INVOICE"))
        assertEquals(PaymentStatus.PENDING_INVOICE, PaymentStatus.normalize("pending"))
        assertEquals(PaymentStatus.PENDING_INVOICE, PaymentStatus.normalize("Pending Invoice"))
        assertEquals(PaymentStatus.CREDIT_ACCOUNT, PaymentStatus.normalize("CREDIT_ACCOUNT"))
        assertEquals(PaymentStatus.CREDIT_ACCOUNT, PaymentStatus.normalize("credit"))
        assertEquals(PaymentStatus.CANCELLED, PaymentStatus.normalize("CANCELLED"))
        assertEquals(PaymentStatus.CANCELLED, PaymentStatus.normalize("cancelled"))

        // Unrecognized / blank / future statuses must fail-closed
        val invalidStatuses = listOf("", "   ", "UNKNOWN", "INVALID", "COMPLETED", "PROCESSED", "REFUNDED_STATE", "some_random_string")
        for (invalid in invalidStatuses) {
            try {
                PaymentStatus.normalize(invalid)
                fail("PaymentStatus.normalize should throw IllegalArgumentException for '$invalid'")
            } catch (e: IllegalArgumentException) {
                // Expected fail-closed behavior
            }
            assertNull(PaymentStatus.normalizeOrNull(invalid))
            assertFalse(PaymentStatus.isValid(invalid))
        }
    }

    @Test
    fun testExecutePaymentTransaction_idempotencyReplayAndConflict() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 205, branchId = branchA, stock = 20, price = 2000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 1)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 5, name = "Charlie", phoneNumber = "08011223344", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        val payGlobalId = "PAY_IDEMP_TEST_001"
        val payment1 = PaymentTransaction(
            paymentGlobalId = payGlobalId,
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        // 1. Initial execution succeeds
        dao.executePaymentTransaction(payment1)
        var payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)
        assertEquals(1000.0, payments[0].amount, 0.001)

        // 2. Exact replay is idempotent (no duplicates added)
        val paymentReplay = payment1.copy(id = 0)
        dao.executePaymentTransaction(paymentReplay)
        payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)

        // 3. Conflicting replay with same globalId but different amount fails closed
        val paymentConflict = payment1.copy(id = 0, amount = 1500.0)
        try {
            dao.executePaymentTransaction(paymentConflict)
            fail("Expected conflicting duplicate paymentGlobalId to throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Conflicting duplicate payment"))
        }
    }

    @Test
    fun testExecutePaymentTransaction_cannotExceedGrandTotal() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 206, branchId = branchA, stock = 20, price = 1000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 2) // Grand total = 2000.0

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 6, name = "David", phoneNumber = "08011223355", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        val payment1 = PaymentTransaction(
            paymentGlobalId = "PAY_OVERPAY_001",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0,
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(payment1)

        // Payment 2 exceeds remaining balance (1500 + 1000 = 2500 > 2000)
        val payment2 = PaymentTransaction(
            paymentGlobalId = "PAY_OVERPAY_002",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            originatingUserUid = testUserUid
        )

        try {
            dao.executePaymentTransaction(payment2)
            fail("Expected overpayment to throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("exceed sale grandTotal"))
        }
    }

    @Test
    fun testExecutePaymentTransaction_cancelledSale_rejected() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 207, branchId = branchA, stock = 20, price = 1000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 1)

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 7, name = "Eve", phoneNumber = "08011223366", branchId = branchA),
            paymentStatus = PaymentStatus.CANCELLED,
            isInvoice = false
        )
        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        val payment = PaymentTransaction(
            paymentGlobalId = "PAY_CANCELLED_001",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            originatingUserUid = testUserUid
        )

        try {
            dao.executePaymentTransaction(payment)
            fail("Expected payment on CANCELLED sale to throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Cannot record payment for CANCELLED sale"))
        }
    }

    @Test
    fun testSaleReturn_refundValidation_and_limits() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 208, branchId = branchA, stock = 20, price = 2000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 2) // Grand total = 4000.0

        val result = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 8, name = "Frank", phoneNumber = "08011223377", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        assertTrue(result.isSuccess)
        val saleTx = result.getOrNull()!!

        // Verify upfront payment was recorded
        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)
        assertEquals(4000.0, payments[0].amount, 0.001)

        // 1. Partial refund of 2000.0 succeeds
        val returnTxId = "RET_001"
        val refundPayment1 = PaymentTransaction(
            paymentGlobalId = "REF_001",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )

        dao.executeSaleReturnTransaction(
            returnTransactionId = returnTxId,
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 19)), // 1 returned
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refundPayment1
        )

        val txPaymentsAfterRefund = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, txPaymentsAfterRefund.size)

        // 2. Second refund of 3000.0 exceeds remaining refundable amount (4000 - 2000 = 2000)
        val refundPayment2 = PaymentTransaction(
            paymentGlobalId = "REF_002",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 3000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )

        try {
            dao.executeSaleReturnTransaction(
                returnTransactionId = "RET_002",
                originalSaleTransactionId = saleTx.clientTransactionId,
                branchId = branchA,
                userUid = testUserUid,
                restoredBatches = listOf(batch.copy(stockQuantity = 20)),
                ledgerEntries = emptyList(),
                outboxRecords = emptyList(),
                refundPayment = refundPayment2
            )
            fail("Expected excessive refund to throw IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("exceeds remaining refundable amount"))
        }
    }
}
