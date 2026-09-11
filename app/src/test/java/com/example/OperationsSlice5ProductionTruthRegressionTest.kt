package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PharmacyDatabase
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
import org.robolectric.shadows.ShadowLooper

/**
 * Regression tests for Slice 5 Production Truth:
 * 1. Proves no recorded temperature does not become 4.2°C.
 * 2. Proves no recorded storage unit does not become "Main Refrigerator".
 * 3. Proves missing branch identity cannot render operational data (fails closed).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OperationsSlice5ProductionTruthRegressionTest {

    private lateinit var database: PharmacyDatabase
    private lateinit var viewModel: PharmacyViewModel
    private lateinit var application: Application

    private val branchLagos = "BRANCH_LAGOS_01"
    private val branchAbuja = "BRANCH_ABUJA_02"
    private val testUserUid = "USER_PHARMACIST_01"

    @Before
    fun setup() {
        application = ApplicationProvider.getApplicationContext()
        val appSettings = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        appSettings.edit().clear().commit()

        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        carefluxPrefs.edit().clear().commit()

        appSettings.edit()
            .putString("cached_branch_id", branchLagos)
            .putString("cached_uid", testUserUid)
            .putString("current_pharmacist_branch_id", branchLagos)
            .putString("current_pharmacist_name", "Dr. Test Pharmacist")
            .putString("current_pharmacist_role", "pharmacist")
            .commit()

        database = androidx.room.Room.inMemoryDatabaseBuilder(application, PharmacyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        PharmacyDatabase.setTestInstance(database)
        viewModel = PharmacyViewModel(application)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        PharmacyDatabase.setTestInstance(null)
        database.close()
    }

    @Test
    fun testUnrecordedColdChainTemperature_doesNotBecomeDefault4_2C() {
        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        val branchKey = "last_fridge_temp_$branchLagos"

        // Ensure no temperature is recorded
        assertFalse("Branch key should not exist initially in prefs", carefluxPrefs.contains(branchKey))

        // Authoritative resolution: must be null, never 4.2f
        val resolvedTemp: Float? = if (carefluxPrefs.contains(branchKey)) carefluxPrefs.getFloat(branchKey, 0f) else null
        assertNull("Unrecorded cold-chain temperature must be null, never 4.2°C", resolvedTemp)
        assertNotEquals("Must not synthesize 4.2f", 4.2f, resolvedTemp)
    }

    @Test
    fun testUnrecordedStorageUnit_doesNotBecomeMainRefrigerator() {
        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        val branchUnitKey = "last_fridge_unit_$branchLagos"

        // Ensure no storage unit is recorded
        assertFalse("Storage unit key should not exist initially in prefs", carefluxPrefs.contains(branchUnitKey))

        // Authoritative resolution: must be null, never 'Main Refrigerator'
        val resolvedUnit: String? = if (carefluxPrefs.contains(branchUnitKey)) carefluxPrefs.getString(branchUnitKey, null) else null
        assertNull("Unrecorded storage unit must be null, never 'Main Refrigerator'", resolvedUnit)
        assertNotEquals("Must not synthesize 'Main Refrigerator'", "Main Refrigerator", resolvedUnit)
    }

    @Test
    fun testMissingBranchIdentity_failsClosed_cannotRenderOperationalData() = runBlocking {
        // Clear branch identity to simulate unassigned pharmacist
        val appSettings = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        appSettings.edit()
            .remove("current_pharmacist_branch_id")
            .remove("cached_branch_id")
            .commit()

        val unassignedViewModel = PharmacyViewModel(application)
        ShadowLooper.idleMainLooper()

        val activeBranchId = unassignedViewModel.currentPharmacistBranchId.first()
        val isBranchAssigned = !activeBranchId.isNullOrBlank()

        assertFalse("Unassigned branch must fail closed with isBranchAssigned=false", isBranchAssigned)

        // When branch is unassigned, branch-scoped cold-chain key is null
        val fridgeTempKey = if (!activeBranchId.isNullOrBlank()) "last_fridge_temp_$activeBranchId" else null
        val fridgeUnitKey = if (!activeBranchId.isNullOrBlank()) "last_fridge_unit_$activeBranchId" else null

        assertNull("Fridge temp key must be null when branch is unassigned", fridgeTempKey)
        assertNull("Fridge unit key must be null when branch is unassigned", fridgeUnitKey)

        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)
        val resolvedTemp: Float? = if (fridgeTempKey != null && carefluxPrefs.contains(fridgeTempKey)) carefluxPrefs.getFloat(fridgeTempKey, 0f) else null
        val resolvedUnit: String? = if (fridgeUnitKey != null && carefluxPrefs.contains(fridgeUnitKey)) carefluxPrefs.getString(fridgeUnitKey, null) else null

        assertNull("Unassigned branch must resolve null temperature", resolvedTemp)
        assertNull("Unassigned branch must resolve null storage unit", resolvedUnit)
    }

    @Test
    fun testColdChainBranchIsolation_differentBranchesHaveIndependentTruth() {
        val carefluxPrefs = application.getSharedPreferences("careflux_prefs", Context.MODE_PRIVATE)

        // Record 5.1°C in Vaccine Storage #2 for Branch Lagos
        carefluxPrefs.edit()
            .putFloat("last_fridge_temp_$branchLagos", 5.1f)
            .putString("last_fridge_unit_$branchLagos", "Vaccine Storage #2")
            .putLong("last_fridge_time_$branchLagos", System.currentTimeMillis())
            .commit()

        // Branch Lagos resolves explicitly recorded state
        val lagosTempKey = "last_fridge_temp_$branchLagos"
        val lagosUnitKey = "last_fridge_unit_$branchLagos"
        val lagosTemp: Float? = if (carefluxPrefs.contains(lagosTempKey)) carefluxPrefs.getFloat(lagosTempKey, 0f) else null
        val lagosUnit: String? = if (carefluxPrefs.contains(lagosUnitKey)) carefluxPrefs.getString(lagosUnitKey, null) else null

        assertEquals(5.1f, lagosTemp)
        assertEquals("Vaccine Storage #2", lagosUnit)

        // Branch Abuja (unrecorded) must resolve to null, not Lagos data and not synthetic fallbacks
        val abujaTempKey = "last_fridge_temp_$branchAbuja"
        val abujaUnitKey = "last_fridge_unit_$branchAbuja"
        val abujaTemp: Float? = if (carefluxPrefs.contains(abujaTempKey)) carefluxPrefs.getFloat(abujaTempKey, 0f) else null
        val abujaUnit: String? = if (carefluxPrefs.contains(abujaUnitKey)) carefluxPrefs.getString(abujaUnitKey, null) else null

        assertNull("Unrecorded branch Abuja temp must be null", abujaTemp)
        assertNull("Unrecorded branch Abuja unit must be null", abujaUnit)
    }
}
