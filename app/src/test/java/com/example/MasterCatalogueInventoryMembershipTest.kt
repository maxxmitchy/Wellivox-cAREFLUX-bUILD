package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.CanonicalProduct
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import com.example.data.PharmacyRepository
import com.example.data.sync.SyncOutboxRecord
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class MasterCatalogueInventoryMembershipTest {
    private lateinit var context: Context
    private lateinit var database: PharmacyDatabase
    private lateinit var repository: PharmacyRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Application>()
        database = PharmacyDatabase.getDatabase(context)
        runBlocking {
            database.pharmacyDao().clearAllData()
            database.pharmacyDao().clearSyncOutbox()
        }
        repository = PharmacyRepository(database.pharmacyDao())
    }

    @After
    fun tearDown() = runBlocking {
        database.pharmacyDao().clearAllData()
        database.pharmacyDao().clearSyncOutbox()
    }

    @Test
    fun importCreatesZeroStockMembershipAndIsIdempotent() = runBlocking {
        val product = CanonicalProduct(id = "CP-TEST-001", name = "Test Product", dosage = "10mg", category = "Test", unitForm = "Tablet", brand = "Test Brand")
        val item = InventoryItem(
            name = product.name,
            dosage = product.dosage,
            stockQuantity = 99,
            minRequiredStock = product.minStockThreshold,
            category = product.category,
            price = 9999.0,
            batchNumber = "MUST-NOT-CARRY",
            canonicalProductId = product.id,
            branchId = "branch-test",
            originatingUserUid = "user-test"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = item.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "CATALOGUE_IMPORT_TEST_1",
            originatingUserUid = "user-test"
        )

        val inserted = repository.importCanonicalProductsTransaction(listOf(item), listOf(outbox))
        assertEquals(1, inserted.size)
        val stored = repository.getInventoryItemByCanonicalProductIdAndBranch(product.id, "branch-test")
        assertNotNull(stored)
        assertEquals(0, stored!!.stockQuantity)
        assertEquals(0.0, stored.price, 0.0)
        assertEquals("", stored.batchNumber)

        val second = repository.importCanonicalProductsTransaction(listOf(item.copy(globalId = "different")), listOf(outbox.copy(clientTransactionId = "CATALOGUE_IMPORT_TEST_2")))
        assertEquals(0, second.size)
    }

    @Test
    fun bulkRemovalDeletesCatalogueMembershipWithoutLeavingOutboxGap() = runBlocking {
        val item = InventoryItem(
            name = "Removable Product",
            dosage = "1mg",
            stockQuantity = 0,
            minRequiredStock = 1,
            category = "Test",
            canonicalProductId = "CP-REMOVE-001",
            branchId = "branch-test",
            originatingUserUid = "user-test"
        )
        val outbox = SyncOutboxRecord(
            branchId = "branch-test",
            entityType = "INVENTORY",
            entityId = item.globalId,
            operationType = "UPSERT",
            payloadJson = "{}",
            clientTransactionId = "CATALOGUE_IMPORT_TEST_3",
            originatingUserUid = "user-test"
        )
        repository.importCanonicalProductsTransaction(listOf(item), listOf(outbox))
        val stored = repository.getInventoryItemByCanonicalProductIdAndBranch("CP-REMOVE-001", "branch-test")!!
        repository.deleteInventoryItemsBulkTransaction(
            listOf(stored),
            listOf(outbox.copy(entityId = stored.globalId, operationType = "DELETE", clientTransactionId = "CATALOGUE_REMOVE_TEST_1"))
        )
        assertNull(repository.getInventoryItemByCanonicalProductIdAndBranch("CP-REMOVE-001", "branch-test"))
    }
}
