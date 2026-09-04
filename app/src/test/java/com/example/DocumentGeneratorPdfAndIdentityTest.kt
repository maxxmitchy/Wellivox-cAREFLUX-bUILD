package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.data.Customer
import com.example.data.CustomerMedication
import com.example.data.InventoryItem
import com.example.data.PharmacyDatabase
import com.example.ui.CartItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [DocumentGeneratorPdfAndIdentityTest.ShadowCustomPdfDocument::class, DocumentGeneratorPdfAndIdentityTest.ShadowRecordingCanvas::class])
class DocumentGeneratorPdfAndIdentityTest {

    @Implements(android.graphics.pdf.PdfDocument::class)
    class ShadowCustomPdfDocument {
        private var isClosed = false

        @Implementation
        fun __constructor__() {
            isClosed = false
        }

        @Implementation
        fun startPage(pageInfo: android.graphics.pdf.PdfDocument.PageInfo): android.graphics.pdf.PdfDocument.Page {
            if (isClosed) throw IllegalStateException("document is closed!")
            val canvas = Canvas()
            val constructor = android.graphics.pdf.PdfDocument.Page::class.java.getDeclaredConstructor(
                Canvas::class.java,
                android.graphics.pdf.PdfDocument.PageInfo::class.java
            ).apply { isAccessible = true }
            return constructor.newInstance(canvas, pageInfo)
        }

        @Implementation
        fun finishPage(page: android.graphics.pdf.PdfDocument.Page) {
            if (isClosed) throw IllegalStateException("document is closed!")
        }

        @Implementation
        fun writeTo(out: OutputStream) {
            if (isClosed) throw IllegalStateException("document is closed!")
            val pdfHeader = "%PDF-1.4\n%âãÏÓ\n"
            val textStream = recordedDrawnTexts.joinToString("\n") { "BT /F1 12 Tf ($it) Tj ET" }
            val pdfContent = "$pdfHeader\n$textStream\n%%EOF\n"
            out.write(pdfContent.toByteArray(Charsets.ISO_8859_1))
        }

        @Implementation
        fun close() {
            isClosed = true
        }
    }

    @Implements(Canvas::class)
    class ShadowRecordingCanvas {
        @Implementation
        fun drawText(text: String, x: Float, y: Float, paint: android.graphics.Paint?) {
            recordedDrawnTexts.add(text)
        }

        @Implementation
        fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: android.graphics.Paint?) {
            recordedBitmapDrawCount++
        }
    }

    companion object {
        val recordedDrawnTexts = mutableListOf<String>()
        var recordedBitmapDrawCount = 0
    }

    private lateinit var context: Context

    @Before
    fun setUp() {
        clearFileProviderCache()
        recordedDrawnTexts.clear()
        recordedBitmapDrawCount = 0
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        clearFileProviderCache()
        recordedDrawnTexts.clear()
        recordedBitmapDrawCount = 0
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun clearFileProviderCache() {
        try {
            val sCacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            (sCacheField.get(null) as? java.util.Map<*, *>)?.clear()
        } catch (_: Throwable) {}
    }

    private fun createSampleCartItems(): List<CartItem> {
        val inv = InventoryItem(
            id = 101,
            name = "Amoxicillin 500mg",
            category = "Antibiotics",
            price = 2500.0,
            stockQuantity = 50,
            minRequiredStock = 10,
            dosage = "500mg",
            expiryDate = System.currentTimeMillis() + 86400000000L
        )
        return listOf(CartItem(inventoryItem = inv, quantity = 2))
    }

    @Test
    fun testGenerateDocument_producesValidPdfFileWithDirectRendering() {
        val (uri, fileName) = DocumentGenerator.generateDocument(
            context = context,
            isInvoice = false,
            cartItems = createSampleCartItems(),
            deliveryFee = 500.0,
            totalAmount = 5500.0,
            customerName = "John Doe",
            customerPhone = "+234 801 123 4567",
            deliveryAddress = "In-Store Pickup",
            pharmacistName = "Pharm. Jane Smith",
            pharmacyName = "Apex Care Pharmacy"
        )

        assertNotNull("Generated URI should not be null", uri)
        assertNotNull("Generated filename should not be null", fileName)
        assertTrue("Filename must end with .pdf", fileName!!.endsWith(".pdf"))

        val file = File(context.filesDir, fileName)
        assertTrue("File should exist on disk", file.exists())
        assertTrue("File size should be greater than zero", file.length() > 0)

        // Verify PDF Magic Header: %PDF-
        val bytes = ByteArray(5)
        FileInputStream(file).use { it.read(bytes) }
        val header = String(bytes)
        assertEquals("%PDF-", header)
    }

    @Test
    fun testGenerateDocument_invoice_producesValidPdf() {
        val (uri, fileName) = DocumentGenerator.generateDocument(
            context = context,
            isInvoice = true,
            cartItems = createSampleCartItems(),
            deliveryFee = 1000.0,
            totalAmount = 6000.0,
            customerName = "Alice Brown",
            customerPhone = "+234 802 987 6543",
            deliveryAddress = "12 Victoria Island, Lagos",
            pharmacistName = "Pharm. Jane Smith",
            pharmacyName = "Apex Care Pharmacy",
            bankName = "Access Bank",
            accountName = "Apex Care Ltd",
            accountNumber = "0123456789"
        )

        assertNotNull(uri)
        assertNotNull(fileName)
        assertTrue(fileName!!.endsWith(".pdf"))

        val file = File(context.filesDir, fileName)
        assertTrue(file.exists())
        val bytes = ByteArray(5)
        FileInputStream(file).use { it.read(bytes) }
        assertEquals("%PDF-", String(bytes))
    }

    @Test
    fun testGenerateDocument_missingIdentity_doesNotProduceFabricatedValues() {
        // Clear prefs to ensure no cached fallback exists
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val (_, fileName) = DocumentGenerator.generateDocument(
            context = context,
            isInvoice = false,
            cartItems = createSampleCartItems(),
            deliveryFee = 0.0,
            totalAmount = 5000.0,
            customerName = "Anonymous",
            customerPhone = "",
            deliveryAddress = "In-Store Pickup",
            pharmacistName = null,
            pharmacyName = null,
            bankName = null,
            accountName = null,
            accountNumber = null
        )

        assertNotNull(fileName)
        val file = File(context.filesDir, fileName!!)
        assertTrue(file.exists())

        // Read entire PDF file content as text / binary string
        val content = file.readBytes().toString(Charsets.ISO_8859_1)

        // Assert NO fabricated placeholder values exist
        assertFalse("Should not contain fabricated pharmacy name", content.contains("Careflux Pharmacy"))
        assertFalse("Should not contain fabricated pharmacist name", content.contains("Licensed Pharmacist"))
        assertFalse("Should not contain fabricated account name", content.contains("Official Dispensary Account"))
        assertFalse("Should not contain fabricated contact phrase", content.contains("Contact Pharmacy"))
        assertFalse("Should not contain fabricated branch code", content.contains("CFX-DISP"))
        assertFalse("Should not contain hardcoded Providus Bank", content.contains("Providus Bank"))
        assertFalse("Should not contain hardcoded account 9647652247", content.contains("9647652247"))
        assertFalse("Should not contain hardcoded street address", content.contains("26A, Jasmine Road"))
        assertFalse("Should not contain hardcoded phone number", content.contains("+234 814 757 8314"))
    }

    @Test
    fun testPatientTreatmentHistoryReport_directPdfRenderingAndIdentity() {
        val customer = Customer(
            id = 42,
            name = "Sarah Connor",
            phoneNumber = "+234 809 555 1234",
            email = "sarah@skynet.com",
            age = 35,
            gender = "Female",
            city = "Yaba",
            state = "Lagos",
            branchId = "BRANCH-YABA-01"
        )

        val meds = listOf(
            CustomerMedication(
                id = 1,
                customerId = 42,
                inventoryItemId = 101,
                medicationName = "Metformin 500mg",
                customDosage = "1 tablet twice daily",
                cost = 1800.0,
                cycleDays = 30,
                dateAdded = System.currentTimeMillis() - 100000,
                nextRefillDate = System.currentTimeMillis() + 864000000
            )
        )

        val result = DocumentGenerator.generatePatientTreatmentHistoryReport(
            context = context,
            customer = customer,
            medications = meds,
            pharmacyName = "Authoritative Metro Pharmacy",
            pharmacistName = "Pharm. Tunde Adeleke"
        )

        assertNotNull(result.pdfUri)
        assertNotNull(result.pdfFile)
        assertTrue(result.pdfFile!!.exists())
        assertTrue(result.pdfFile!!.name.endsWith(".pdf"))

        val bytes = ByteArray(5)
        FileInputStream(result.pdfFile!!).use { it.read(bytes) }
        assertEquals("%PDF-", String(bytes))

        val content = result.pdfFile!!.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("Should not contain fabricated CFX-DISP", content.contains("CFX-DISP"))
        assertFalse("Should not contain fabricated phone", content.contains("+234 814 757 8314"))
    }

    @Test
    fun testDirectPdfRendering_doesNotDrawFullPageBitmapOnPageCanvas() {
        recordedBitmapDrawCount = 0

        val (_, fileName) = DocumentGenerator.generateDocument(
            context = context,
            isInvoice = false,
            cartItems = createSampleCartItems(),
            deliveryFee = 200.0,
            totalAmount = 5200.0,
            customerName = "Vector Verification",
            customerPhone = "+234 800 000 0000",
            deliveryAddress = "In-Store Pickup",
            pharmacistName = "Pharm. Test",
            pharmacyName = "Direct Vector Pharmacy"
        )

        assertNotNull(fileName)
        assertEquals("Direct vector PDF must not call drawBitmap on the page canvas", 0, recordedBitmapDrawCount)
    }

    @Test
    fun testGenerateDocument_authoritativeIdentityRenderedCorrectly() {
        recordedDrawnTexts.clear()

        DocumentGenerator.generateDocument(
            context = context,
            isInvoice = true,
            cartItems = createSampleCartItems(),
            deliveryFee = 500.0,
            totalAmount = 5500.0,
            customerName = "Mrs. Authoritative",
            customerPhone = "+234 803 111 2222",
            deliveryAddress = "Plot 5 Commercial Area",
            pharmacistName = "Pharm. Olumide Johnson",
            pharmacyName = "First Heritage Pharmacy Ltd",
            bankName = "Guaranty Trust Bank",
            accountName = "First Heritage Pharma",
            accountNumber = "0987654321"
        )

        assertTrue("Should draw authoritative pharmacy name. Drawn: $recordedDrawnTexts", recordedDrawnTexts.any { it.contains("First Heritage Pharmacy Ltd") })
        assertTrue("Should draw authoritative pharmacist name. Drawn: $recordedDrawnTexts", recordedDrawnTexts.any { it.contains("Pharm. Olumide Johnson") })
        assertTrue("Should draw authoritative bank name. Drawn: $recordedDrawnTexts", recordedDrawnTexts.any { it.contains("Guaranty Trust Bank") })
        assertTrue("Should draw authoritative account name. Drawn: $recordedDrawnTexts", recordedDrawnTexts.any { it.contains("First Heritage Pharma") })
        assertTrue("Should draw authoritative account number. Drawn: $recordedDrawnTexts", recordedDrawnTexts.any { it.contains("0987654321") })
    }
}
