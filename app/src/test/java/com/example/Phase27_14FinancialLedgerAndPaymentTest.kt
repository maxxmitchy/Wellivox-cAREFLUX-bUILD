package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.data.sync.SyncOutboxRecord
import com.example.ui.CartItem
import com.example.ui.PharmacyViewModel
import kotlinx.coroutines.flow.first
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
            dao.clearReceipts()
        }
        repository = PharmacyRepository(dao)
        val testUser = runBlocking {
            repository.getOrCreateLocalUser(
                globalId = testUserUid,
                fullName = "Test Pharmacist",
                phoneNumber = "+2348000000000",
                role = "Pharmacist"
            ).also {
                repository.ensureUserBranchAccess(
                    userId = it.id,
                    branchId = branchA,
                    isPrimary = true
                )
            }
        }
        viewModel = PharmacyViewModel(context as Application)
        // This suite exercises checkout/payment invariants, not asynchronous sign-in.
        // Explicitly seed the same branch and UID in ViewModel state after startup
        // so its startup authorization coroutine cannot erase the test session.
        viewModel.setActiveBranchIdForTesting(branchA)
        viewModel.setCurrentUserUidForTesting(testUserUid)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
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
            dao.clearReceipts()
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
            supplier = "PharmaCorp",
            status = status,
            globalId = globalId,
            branchId = branchId,
            originatingUserUid = testUserUid,
            updatedAt = System.currentTimeMillis()
        )
        dao.insertInventoryBatch(batch)
        return Pair(item, batch)
    }

    // 1. unknown PaymentStatus fails closed
    @Test(expected = IllegalArgumentException::class)
    fun test1_unknownPaymentStatus_failsClosed() {
        PaymentStatus.normalize("SOME_UNKNOWN_STATUS")
    }

    // 2. blank PaymentStatus fails closed
    @Test(expected = IllegalArgumentException::class)
    fun test2_blankPaymentStatus_failsClosed() {
        PaymentStatus.normalize("")
    }

    // 3. valid PaymentStatus succeeds
    @Test
    fun test3_validPaymentStatus_succeeds() {
        assertEquals(PaymentStatus.PAID, PaymentStatus.normalize("PAID"))
        assertEquals(PaymentStatus.PAID, PaymentStatus.normalize("paid"))
        assertEquals(PaymentStatus.PENDING_INVOICE, PaymentStatus.normalize("PENDING_INVOICE"))
        assertEquals(PaymentStatus.PENDING_INVOICE, PaymentStatus.normalize("Pending"))
        assertEquals(PaymentStatus.CREDIT_ACCOUNT, PaymentStatus.normalize("CREDIT_ACCOUNT"))
        assertEquals(PaymentStatus.CANCELLED, PaymentStatus.normalize("CANCELLED"))
        assertEquals(PaymentStatus.PARTIALLY_PAID, PaymentStatus.normalize("PARTIALLY_PAID"))
        assertEquals(PaymentStatus.REFUNDED, PaymentStatus.normalize("REFUNDED"))
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, PaymentStatus.normalize("PARTIALLY_REFUNDED"))
    }

    // 4. identical payment replay is idempotent
    @Test
    fun test4_identicalPaymentReplay_isIdempotent() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 201, branchId = branchA, stock = 20, price = 1000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 2) // total 2000.0

        val res = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 1, name = "Alice", phoneNumber = "08011223344", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        assertTrue(res.isSuccess)
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val payGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1"
        val payment1 = PaymentTransaction(
            paymentGlobalId = payGlobalId,
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        dao.executePaymentTransaction(payment1)
        val list1 = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, list1.size)

        // Replay identical payment
        dao.executePaymentTransaction(payment1)
        val list2 = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, list2.size)
        assertEquals(1000.0, list2[0].amount, 0.001)
    }

    // 5. conflicting paymentGlobalId fails closed
    @Test
    fun test5_conflictingPaymentGlobalId_failsClosed() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 202, branchId = branchA, stock = 20, price = 1000.0)
        val cartItem = CartItem(inventoryItem = item, quantity = 2)

        val res = viewModel.completeCheckout(
            cartItems = listOf(cartItem),
            customer = Customer(id = 2, name = "Bob", phoneNumber = "08011223355", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val payGlobalId = "PAY_CONFLICT_001"
        val payment1 = PaymentTransaction(
            paymentGlobalId = payGlobalId,
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(payment1)

        val paymentConflicting = payment1.copy(amount = 700.0)
        try {
            dao.executePaymentTransaction(paymentConflicting)
            fail("Expected conflicting duplicate payment to throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Conflicting duplicate payment transaction"))
        }
    }

    // 6. same payment ID + different amount fails
    @Test(expected = IllegalStateException::class)
    fun test6_samePaymentId_differentAmount_fails() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 203, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 3, name = "Charlie", phoneNumber = "08011223366", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_6",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
        dao.executePaymentTransaction(pay.copy(amount = 600.0))
    }

    // 7. same payment ID + different branch fails
    @Test(expected = IllegalStateException::class)
    fun test7_samePaymentId_differentBranch_fails() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 204, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 4, name = "Dave", phoneNumber = "08011223377", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_7",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
        dao.executePaymentTransaction(pay.copy(branchId = branchB))
    }

    // 8. same payment ID + different clientTransactionId fails
    @Test(expected = IllegalStateException::class)
    fun test8_samePaymentId_differentClientTxId_fails() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 205, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 5, name = "Eve", phoneNumber = "08011223388", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_8",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
        dao.executePaymentTransaction(pay.copy(clientTransactionId = "OTHER_TX_123"))
    }

    // 9. same payment ID + different paymentMethod fails
    @Test(expected = IllegalStateException::class)
    fun test9_samePaymentId_differentPaymentMethod_fails() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 206, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 6, name = "Fred", phoneNumber = "08011223399", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_9",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
        dao.executePaymentTransaction(pay.copy(paymentMethod = "Card"))
    }

    // 10. same payment ID + different transactionType fails
    @Test(expected = IllegalStateException::class)
    fun test10_samePaymentId_differentTransactionType_fails() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 207, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 7, name = "George", phoneNumber = "08011223300", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_10",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
        dao.executePaymentTransaction(pay.copy(transactionType = "CREDIT_SETTLEMENT"))
    }

    // 11. legitimate second payment remains distinct
    @Test
    fun test11_legitimateSecondPayment_remainsDistinct() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 208, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 2)), // 2000.0
            customer = Customer(id = 8, name = "Helen", phoneNumber = "08011223311", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 800.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        val pay2 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1200.0,
            paymentMethod = "Transfer",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay1)
        dao.executePaymentTransaction(pay2)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, payments.size)
        assertEquals(2000.0, payments.sumOf { it.amount }, 0.001)
    }

    // 12. payment cannot exceed grandTotal
    @Test(expected = IllegalArgumentException::class)
    fun test12_paymentCannotExceedGrandTotal() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 209, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)), // 1000.0
            customer = Customer(id = 9, name = "Ian", phoneNumber = "08011223322", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_12",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0, // exceeds 1000.0
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
    }

    // 13. partial payment works
    @Test
    fun test13_partialPayment_works() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 210, branchId = branchA, stock = 20, price = 2500.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)), // 2500.0
            customer = Customer(id = 10, name = "Jack", phoneNumber = "08011223333", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val partialPay = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(
            payment = partialPay,
            updatedSaleTransaction = saleTx.copy(paymentStatus = PaymentStatus.PARTIALLY_PAID)
        )

        val updatedSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertNotNull(updatedSale)
        assertEquals(PaymentStatus.PARTIALLY_PAID, updatedSale!!.paymentStatus)
    }

    // 14. final settlement calculates exact remaining amount
    @Test
    fun test14_finalSettlement_calculatesExactRemainingAmount() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 211, branchId = branchA, stock = 20, price = 3000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)), // 3000.0
            customer = Customer(id = 11, name = "Kelly", phoneNumber = "08011223344", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        // Insert matching receipt
        val receipt = Receipt(
            id = 211,
            customerName = "Kelly",
            totalAmount = saleTx.grandTotal,
            imageFileName = "invoice_${saleTx.clientTransactionId}.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        // Partial payment 1000
        val partialPay = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(payment = partialPay)

        // Settle invoice via updateReceiptSync
        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))

        val allPayments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, allPayments.size)
        val secondPayment = allPayments.first { it.paymentGlobalId != partialPay.paymentGlobalId }
        assertEquals(2000.0, secondPayment.amount, 0.001) // Exactly 3000 - 1000 = 2000
    }

    // 15. cancelled sale rejects payment
    @Test(expected = IllegalStateException::class)
    fun test15_cancelledSale_rejectsPayment() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 212, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 12, name = "Leo", phoneNumber = "08011223355", branchId = branchA),
            paymentStatus = PaymentStatus.CANCELLED,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_TEST_15",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(pay)
    }

    // 22. invoice settlement is atomic
    @Test
    fun test22_invoiceSettlement_isAtomic() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 213, branchId = branchA, stock = 20, price = 1500.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 13, name = "Mona", phoneNumber = "08011223366", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val receipt = Receipt(
            id = 213,
            customerName = "Mona",
            totalAmount = saleTx.grandTotal,
            imageFileName = "invoice_${saleTx.clientTransactionId}.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        val pay = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        val outbox = SyncOutboxRecord(
            branchId = branchA,
            entityType = "PAYMENT",
            entityId = pay.paymentGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = saleTx.clientTransactionId,
            originatingUserUid = testUserUid
        )

        dao.executeInvoiceSettlementTransaction(
            receipt = receipt.copy(paymentStatus = PaymentStatus.PAID),
            saleTransaction = saleTx.copy(paymentStatus = PaymentStatus.PAID),
            payment = pay,
            outboxRecords = listOf(outbox)
        )

        val updatedReceipt = dao.getReceiptsForBranch(branchA).first().first { it.id == receipt.id }
        val updatedSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        val paymentTx = dao.getPaymentTransactionByGlobalId(pay.paymentGlobalId)
        assertEquals(PaymentStatus.PAID, updatedReceipt.paymentStatus)
        assertEquals(PaymentStatus.PAID, updatedSale!!.paymentStatus)
        assertNotNull(paymentTx)
    }

    // 23. settlement retry is idempotent
    @Test
    fun test23_settlementRetry_isIdempotent() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 214, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 14, name = "Nate", phoneNumber = "08011223377", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val receipt = Receipt(
            id = 214,
            customerName = "Nate",
            totalAmount = saleTx.grandTotal,
            imageFileName = "invoice_${saleTx.clientTransactionId}.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))
        val payments1 = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments1.size)

        // Retry settlement
        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))
        val payments2 = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments2.size)
    }

    // 24. refund cannot exceed collected amount
    @Test(expected = IllegalStateException::class)
    fun test24_refundCannotExceedCollectedAmount_withZeroPayments() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 215, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 15, name = "Oscar", phoneNumber = "08011223388", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_001",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )

        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_001",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )
    }

    // 25. refund cannot exceed remaining refundable amount
    @Test(expected = IllegalArgumentException::class)
    fun test25_refundCannotExceedRemainingRefundableAmount() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 216, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 2)), // 4000.0 paid upfront
            customer = Customer(id = 16, name = "Paul", phoneNumber = "08011223399", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund1 = PaymentTransaction(
            paymentGlobalId = "REF_25_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 3000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_25_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 19)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund1
        )

        // Second refund of 2000 exceeds remaining (4000 - 3000 = 1000)
        val refund2 = PaymentTransaction(
            paymentGlobalId = "REF_25_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_25_2",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund2
        )
    }

    // 26. duplicate refund is idempotent
    @Test
    fun test26_duplicateRefund_isIdempotent() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 217, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 17, name = "Quinn", phoneNumber = "08011223300", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_26_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_26_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )

        // Replay identical refund
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_26_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )
        val refunds = dao.getPaymentsForTransaction(saleTx.clientTransactionId).filter { it.transactionType == "REFUND" }
        assertEquals(1, refunds.size)
    }

    // 27. conflicting refund fails
    @Test(expected = IllegalStateException::class)
    fun test27_conflictingRefund_fails() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 218, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 18, name = "Rita", phoneNumber = "08011223311", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_27_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_27_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )

        // Conflicting amount
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_27_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund.copy(amount = 1500.0)
        )
    }

    // 28. wrong payment lineage fails
    @Test(expected = IllegalArgumentException::class)
    fun test28_wrongPaymentLineage_fails() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 219, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 19, name = "Sam", phoneNumber = "08011223322", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_28_1",
            clientTransactionId = "MISMATCHED_TX_ID",
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_28_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )
    }

    // 29. wrong sale lineage fails
    @Test(expected = IllegalArgumentException::class)
    fun test29_wrongSaleLineage_fails() = runBlocking {
        val (_, batch) = seedItemAndBatch(itemId = 220, branchId = branchA, stock = 20, price = 1000.0)
        val refund = PaymentTransaction(
            paymentGlobalId = "REF_29_1",
            clientTransactionId = "NON_EXISTENT_TX",
            branchId = branchA,
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_29_1",
            originalSaleTransactionId = "NON_EXISTENT_TX",
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )
    }

    // 30. cross-branch refund fails
    @Test(expected = IllegalArgumentException::class)
    fun test30_crossBranchRefund_fails() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 221, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 20, name = "Tina", phoneNumber = "08011223333", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_30_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchB, // wrong branch
            amount = 500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_30_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )
    }

    // 31. full refund works
    @Test
    fun test31_fullRefund_works() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 222, branchId = branchA, stock = 20, price = 1500.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)), // 1500.0
            customer = Customer(id = 21, name = "Uma", phoneNumber = "08011223344", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_31_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_31_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )

        val updatedSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertEquals(PaymentStatus.REFUNDED, updatedSale!!.paymentStatus)
    }

    // 32. partial refund works
    @Test
    fun test32_partialRefund_works() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 223, branchId = branchA, stock = 20, price = 1500.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 2)), // 3000.0
            customer = Customer(id = 22, name = "Victor", phoneNumber = "08011223355", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_32_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_32_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 19)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )

        val updatedSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, updatedSale!!.paymentStatus)
    }

    // 33. multiple partial refunds reconcile correctly
    @Test
    fun test33_multiplePartialRefunds_reconcileCorrectly() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 224, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 3)), // 3000.0
            customer = Customer(id = 23, name = "Wendy", phoneNumber = "08011223366", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val ref1 = PaymentTransaction(
            paymentGlobalId = "REF_33_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_33_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 18)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = ref1
        )
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)!!.paymentStatus)

        val ref2 = PaymentTransaction(
            paymentGlobalId = "REF_33_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_33_2",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = ref2
        )
        assertEquals(PaymentStatus.REFUNDED, dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)!!.paymentStatus)
    }

    // 36. committed payment always has durable outbox lineage
    @Test
    fun test36_committedPayment_hasDurableOutboxLineage() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 225, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 24, name = "Xander", phoneNumber = "08011223377", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val outboxes = dao.getOutboxRecordsForBranch(branchA).first()
        val paymentOutbox = outboxes.firstOrNull { it.entityType == "PAYMENT" }
        assertNotNull(paymentOutbox)
        assertEquals(saleTx.clientTransactionId, paymentOutbox!!.clientTransactionId)
        assertEquals(testUserUid, paymentOutbox.originatingUserUid)
    }

    // 38. customer financial state remains consistent
    @Test
    fun test38_customerFinancialState_remainsConsistent() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 226, branchId = branchA, stock = 20, price = 1200.0)
        val customer = Customer(id = 25, name = "Yara", phoneNumber = "08011223388", branchId = branchA)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = customer,
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val paymentList = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, paymentList.size)
        assertEquals(customer.id, paymentList[0].customerId)
    }

    // 39. receipt cannot independently fabricate payment state
    @Test
    fun test39_receiptCannotIndependentlyFabricatePaymentState() = runBlocking {
        val receipt = Receipt(
            id = 999,
            customerName = "Unlinked Customer",
            totalAmount = 5000.0,
            imageFileName = "receipt_999.jpg",
            paymentStatus = "Paid",
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = ""
        )
        viewModel.updateReceiptSync(receipt)

        // No SaleTransaction or PaymentTransaction is created for unlinked receipt
        val allPayments = dao.getPaymentsForBranch(branchA).first()
        // Verify ledger is untouched
        assertEquals(0, allPayments.size)
    }

    // 41. deterministic settlement identity survives retry
    @Test
    fun test41_deterministicSettlementIdentity_survivesRetry() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 227, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 26, name = "Zack", phoneNumber = "08011223399", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val receipt = Receipt(
            id = 227,
            customerName = "Zack",
            totalAmount = saleTx.grandTotal,
            imageFileName = "invoice_${saleTx.clientTransactionId}.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))
        val p1 = dao.getPaymentsForTransaction(saleTx.clientTransactionId).first()
        assertEquals("PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1", p1.paymentGlobalId)

        // Retry
        viewModel.updateReceiptSync(receipt.copy(paymentStatus = "Paid"))
        val p2 = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, p2.size)
        assertEquals(p1.paymentGlobalId, p2[0].paymentGlobalId)
    }

    // 42. deterministic settlement identity survives offline replay
    @Test
    fun test42_deterministicSettlementIdentity_survivesOfflineReplay() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 228, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 27, name = "Abby", phoneNumber = "08011223300", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }
        val p1 = dao.getPaymentsForTransaction(saleTx.clientTransactionId).first()
        assertEquals("PAY_${branchA}_${saleTx.clientTransactionId}_INIT", p1.paymentGlobalId)
    }

    // 43. two legitimate settlement events never collide
    @Test
    fun test43_twoLegitimateSettlementEvents_neverCollide() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 229, branchId = branchA, stock = 20, price = 4000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 28, name = "Ben", phoneNumber = "08011223311", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val p1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        val p2 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Card",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(p1)
        dao.executePaymentTransaction(p2)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, payments.size)
        assertNotEquals(payments[0].paymentGlobalId, payments[1].paymentGlobalId)
    }

    // 44. concurrent settlement attempts cannot double-charge
    @Test
    fun test44_concurrentSettlementAttempts_cannotDoubleCharge() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 230, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 29, name = "Cara", phoneNumber = "08011223322", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val p1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(p1)

        // Attempting to add another payment of 1000 exceeds grand total of 1000
        val p2 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_SETTLE_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        try {
            dao.executePaymentTransaction(p2)
            fail("Expected second settlement to fail due to grandTotal overpayment guard")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("causes total payments") && e.message!!.contains("to exceed sale grandTotal"))
        }
    }

    // 45. payment sequence allocation is monotonic and durable
    @Test
    fun test45_paymentSequenceAllocation_isMonotonicAndDurable() = runBlocking {
        val clientTxId = "TX_SEQ_TEST_001"
        val seq1 = dao.allocateNextPaymentSequence(clientTxId, branchA)
        val seq2 = dao.allocateNextPaymentSequence(clientTxId, branchA)
        val seq3 = dao.allocateNextPaymentSequence(clientTxId, branchA)

        assertEquals(1, seq1)
        assertEquals(2, seq2)
        assertEquals(3, seq3)

        val persistedSeq = dao.getPaymentSequence(clientTxId, branchA)
        assertNotNull(persistedSeq)
        assertEquals(3, persistedSeq!!.lastSequence)
        assertEquals(branchA, persistedSeq.branchId)
    }

    // 46. concurrent payment sequence allocations produce unique strictly monotonic sequences
    @Test
    fun test46_concurrentPaymentSequenceAllocations_produceUniqueSequences() = runBlocking {
        val clientTxId = "TX_CONCURRENT_SEQ_001"
        val allocatedSequences = java.util.Collections.synchronizedList(mutableListOf<Int>())

        val threads = (1..10).map {
            Thread {
                runBlocking {
                    val seq = dao.allocateNextPaymentSequence(clientTxId, branchA)
                    allocatedSequences.add(seq)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals(10, allocatedSequences.size)
        val uniqueSet = allocatedSequences.toSet()
        assertEquals(10, uniqueSet.size)
        val persistedSeq = dao.getPaymentSequence(clientTxId, branchA)
        assertEquals(10, persistedSeq!!.lastSequence)
    }

    // 47. remote payment ingestion updates PaymentSequence via reconciliation
    @Test
    fun test47_remotePaymentIngestion_updatesPaymentSequence() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 231, branchId = branchA, stock = 20, price = 1000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 30, name = "Dan", phoneNumber = "08011223333", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val remotePayment = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_REMOTE_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        dao.insertPaymentTransaction(remotePayment)
        dao.reconcilePaymentSequence(saleTx.clientTransactionId, branchA, remotePayment.paymentGlobalId)

        val updatedSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNotNull(updatedSeq)
        assertEquals(1, updatedSeq!!.lastSequence)
        assertEquals(remotePayment.paymentGlobalId, updatedSeq.lastPaymentGlobalId)
    }

    // 48. refund updates PaymentSequence for clientTransactionId using authoritative allocator
    @Test
    fun test48_refundUpdatesPaymentSequence() = runBlocking {
        val (item, batch) = seedItemAndBatch(itemId = 232, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 31, name = "Ella", phoneNumber = "08011223344", branchId = branchA),
            paymentStatus = PaymentStatus.PAID,
            isInvoice = false
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        // Checkout created initial payment sequence 1
        val initialSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNotNull(initialSeq)
        assertEquals(1, initialSeq!!.lastSequence)

        val refund = PaymentTransaction(
            paymentGlobalId = "REF_48_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "REFUND",
            originatingUserUid = testUserUid
        )
        dao.executeSaleReturnTransaction(
            returnTransactionId = "RET_48_1",
            originalSaleTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            userUid = testUserUid,
            restoredBatches = listOf(batch.copy(stockQuantity = 20)),
            ledgerEntries = emptyList(),
            outboxRecords = emptyList(),
            refundPayment = refund
        )

        val afterRefundSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNotNull(afterRefundSeq)
        assertEquals(2, afterRefundSeq!!.lastSequence)
        assertEquals(refund.paymentGlobalId, afterRefundSeq.lastPaymentGlobalId)
    }

    // 49. tenancy isolation across different branches for payment sequences
    @Test
    fun test49_tenancyIsolation_forPaymentSequences() = runBlocking {
        val txBranchA = "TX_BRANCH_A_001"
        val txBranchB = "TX_BRANCH_B_001"

        dao.allocateNextPaymentSequence(txBranchA, branchA)
        dao.allocateNextPaymentSequence(txBranchA, branchA)

        dao.allocateNextPaymentSequence(txBranchB, branchB)

        val seqA = dao.getPaymentSequence(txBranchA, branchA)
        val seqB = dao.getPaymentSequence(txBranchB, branchB)

        assertEquals(2, seqA!!.lastSequence)
        assertEquals(branchA, seqA.branchId)

        assertEquals(1, seqB!!.lastSequence)
        assertEquals(branchB, seqB.branchId)
    }

    // 50. atomic rollback ensures payment sequence is not bumped if transaction fails
    @Test
    fun test50_atomicRollback_ensuresPaymentSequenceNotCorrupted() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 233, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 32, name = "Frank", phoneNumber = "08011223355", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        // Initially no sequence allocated yet for pending invoice
        val initialSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNull(initialSeq)

        // Attempting an invalid payment transaction that causes failure (e.g., amount exceeding grandTotal)
        val invalidPayment = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_FAIL",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 99999.0, // Exceeds 2000.0
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        try {
            dao.executePaymentTransaction(
                payment = invalidPayment,
                updatedSaleTransaction = null,
                ledgerEntries = emptyList(),
                outboxRecords = emptyList()
            )
            fail("Expected IllegalArgumentException for overpayment")
        } catch (e: IllegalArgumentException) {
            // Expected
        }

        // Sequence must still be null/unmodified
        val afterFailureSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNull(afterFailureSeq)
    }

    // 51. failed outbox record rolls back financial mutation and sequence allocation
    @Test
    fun test51_failedOutboxRecord_rollsBackPaymentAndSequence() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 234, branchId = branchA, stock = 20, price = 2000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 33, name = "George", phoneNumber = "08011223366", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val validPayment = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        // Invalid outbox record (mismatched branchId)
        val badOutbox = com.example.data.sync.SyncOutboxRecord(
            branchId = "WRONG_BRANCH",
            entityType = "PAYMENT",
            entityId = validPayment.paymentGlobalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            originatingUserUid = testUserUid
        )

        try {
            dao.executePaymentTransaction(
                payment = validPayment,
                updatedSaleTransaction = null,
                ledgerEntries = emptyList(),
                outboxRecords = listOf(badOutbox)
            )
            fail("Expected IllegalArgumentException for mismatched outbox branchId")
        } catch (e: IllegalArgumentException) {
            // Expected
        }

        // Both payment and sequence must be absent
        assertNull(dao.getPaymentTransactionByGlobalId(validPayment.paymentGlobalId))
        assertNull(dao.getPaymentSequence(saleTx.clientTransactionId, branchA))
    }

    // 52. same payment replay does not allocate a new sequence (idempotent no-op)
    @Test
    fun test52_samePaymentReplay_doesNotAllocateNewSequence() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 235, branchId = branchA, stock = 20, price = 3000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 34, name = "Hannah", phoneNumber = "08011223377", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val payment = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 1500.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        dao.executePaymentTransaction(payment)
        val seqAfterFirst = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(1, seqAfterFirst!!.lastSequence)

        // Replay exact same payment
        dao.executePaymentTransaction(payment)
        val seqAfterReplay = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(1, seqAfterReplay!!.lastSequence)

        val allPayments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, allPayments.size)
    }

    // 53. multiple distinct invoice settlements allocate strictly monotonic sequences
    @Test
    fun test53_multipleDistinctSettlements_allocateDistinctSequences() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 236, branchId = branchA, stock = 20, price = 5000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 35, name = "Ian", phoneNumber = "08011223388", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val p1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 2000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        val p2 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 3000.0,
            paymentMethod = "Transfer",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )

        dao.executePaymentTransaction(p1)
        val seq1 = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(1, seq1!!.lastSequence)

        dao.executePaymentTransaction(p2)
        val seq2 = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(2, seq2!!.lastSequence)

        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, payments.size)
        assertEquals(5000.0, payments.sumOf { it.amount }, 0.001)
    }

    // 54. Two-step invoice settlement with replay idempotency
    @Test
    fun test54_twoStepInvoiceSettlement_allocatesSequentialSequences_andReplayIsIdempotent() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 237, branchId = branchA, stock = 100, price = 100000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 36, name = "Julia", phoneNumber = "08011223399", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }
        assertEquals(100000.0, saleTx.grandTotal, 0.001)

        // Initial invoice state - no payments yet
        val initialPayments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(0, initialPayments.size)

        // First settlement: 40,000
        val p1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 40000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(
            payment = p1,
            updatedSaleTransaction = saleTx.copy(paymentStatus = PaymentStatus.PARTIALLY_PAID)
        )

        val seq1 = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNotNull(seq1)
        assertEquals(1, seq1!!.lastSequence)
        assertEquals(p1.paymentGlobalId, seq1.lastPaymentGlobalId)

        // Second settlement: 60,000 (completes full 100,000)
        val p2 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_2",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 60000.0,
            paymentMethod = "Transfer",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(
            payment = p2,
            updatedSaleTransaction = saleTx.copy(paymentStatus = PaymentStatus.PAID, status = "Completed")
        )

        val seq2 = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNotNull(seq2)
        assertEquals(2, seq2!!.lastSequence)
        assertEquals(p2.paymentGlobalId, seq2.lastPaymentGlobalId)

        val allPayments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, allPayments.size)
        assertEquals(100000.0, allPayments.sumOf { it.amount }, 0.001)

        val finalSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertEquals(PaymentStatus.PAID, finalSale!!.paymentStatus)

        // Replay first settlement (40,000 with exact identical immutable fields)
        dao.executePaymentTransaction(p1)

        // Must remain exactly 2 payments, sequence must still be 2, total must still be 100,000
        val afterReplayPayments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(2, afterReplayPayments.size)
        assertEquals(100000.0, afterReplayPayments.sumOf { it.amount }, 0.001)
        val seqAfterReplay = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(2, seqAfterReplay!!.lastSequence)
    }

    // 55. Concurrent settlements allocate distinct sequences without collision
    @Test
    fun test55_concurrentSettlements_allocateDistinctSequences() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 238, branchId = branchA, stock = 50, price = 20000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 37, name = "Kevin", phoneNumber = "08011223300", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val jobCount = 8
        val results = java.util.Collections.synchronizedList(mutableListOf<Int>())

        val threads = (1..jobCount).map {
            Thread {
                runBlocking {
                    val seq = dao.allocateNextPaymentSequence(saleTx.clientTransactionId, branchA)
                    results.add(seq)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals(jobCount, results.size)
        val uniqueSet = results.toSet()
        assertEquals(jobCount, uniqueSet.size)

        val finalSeq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(jobCount, finalSeq!!.lastSequence)
    }

    // 56. Settlement transaction failure rolls back sequence, payment, and sale status
    @Test
    fun test56_settlementFailure_rollsBackSequenceAndPayment() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 239, branchId = branchA, stock = 20, price = 5000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 38, name = "Laura", phoneNumber = "08011223311", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val receipt = Receipt(
            id = 239,
            customerName = "Laura",
            totalAmount = saleTx.grandTotal,
            imageFileName = "invoice_${saleTx.clientTransactionId}.jpg",
            isInvoice = true,
            paymentStatus = "Pending",
            timestamp = System.currentTimeMillis(),
            branchId = branchA,
            originatingUserUid = testUserUid,
            clientTransactionId = saleTx.clientTransactionId
        )
        dao.insertReceipt(receipt)

        // Attempt settlement with invalid outbox branchId to trigger rollback
        val invalidOutbox = SyncOutboxRecord(
            branchId = "MISMATCHED_BRANCH",
            entityType = "PAYMENT",
            entityId = "PAY_FAIL",
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = saleTx.clientTransactionId,
            originatingUserUid = testUserUid
        )

        try {
            dao.executeInvoiceSettlementTransaction(
                receipt = receipt.copy(paymentStatus = PaymentStatus.PAID),
                saleTransaction = saleTx.copy(paymentStatus = PaymentStatus.PAID),
                payment = null,
                outboxRecords = listOf(invalidOutbox)
            )
            fail("Expected IllegalArgumentException to abort transaction")
        } catch (e: IllegalArgumentException) {
            // Expected
        }

        // Must be completely rolled back
        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(0, payments.size)
        val seq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertNull(seq)
        val currentSale = dao.getSaleTransactionByClientTransactionId(saleTx.clientTransactionId)
        assertEquals(PaymentStatus.PENDING_INVOICE, currentSale!!.paymentStatus)
    }

    // 57. Conflicting payment replay fails closed
    @Test
    fun test57_conflictingPaymentReplay_failsClosed() = runBlocking {
        val (item, _) = seedItemAndBatch(itemId = 240, branchId = branchA, stock = 20, price = 8000.0)
        val res = viewModel.completeCheckout(
            cartItems = listOf(CartItem(inventoryItem = item, quantity = 1)),
            customer = Customer(id = 39, name = "Mike", phoneNumber = "08011223322", branchId = branchA),
            paymentStatus = PaymentStatus.PENDING_INVOICE,
            isInvoice = true
        )
        val saleTx = res.getOrElse { run { println("CHECKOUT_FAILURE: ${it.stackTraceToString()}"); throw AssertionError("Checkout failed: ${it.message}", it) } }

        val p1 = PaymentTransaction(
            paymentGlobalId = "PAY_${branchA}_${saleTx.clientTransactionId}_1",
            clientTransactionId = saleTx.clientTransactionId,
            branchId = branchA,
            amount = 4000.0,
            paymentMethod = "Cash",
            transactionType = "PAYMENT",
            originatingUserUid = testUserUid
        )
        dao.executePaymentTransaction(p1)

        // Conflicting payment with same globalId but different amount
        val conflictingPayment = p1.copy(amount = 9999.0)

        try {
            dao.executePaymentTransaction(conflictingPayment)
            fail("Expected IllegalStateException for conflicting duplicate payment")
        } catch (e: IllegalStateException) {
            // Expected fail-closed behavior
        }

        // Ensure database state is pristine: only original p1 exists
        val payments = dao.getPaymentsForTransaction(saleTx.clientTransactionId)
        assertEquals(1, payments.size)
        assertEquals(4000.0, payments[0].amount, 0.001)
        val seq = dao.getPaymentSequence(saleTx.clientTransactionId, branchA)
        assertEquals(1, seq!!.lastSequence)
    }
}
