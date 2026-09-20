package com.example.ui.procurement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.Supplier
import com.example.ui.theme.CarefluxTheme

/**
 * Dialog for editing an existing verified pharmaceutical supplier/vendor profile.
 */
@Composable
fun EditSupplierDialog(
    supplier: Supplier,
    onDismiss: () -> Unit,
    onUpdateSupplier: (
        name: String,
        contactPerson: String,
        email: String,
        phone: String,
        address: String,
        paymentTerms: String,
        leadTimeDays: Int
    ) -> Unit
) {
    var name by remember(supplier.id, supplier.name) { mutableStateOf(supplier.name) }
    var contactPerson by remember(supplier.id, supplier.contactPerson) { mutableStateOf(supplier.contactPerson) }
    var email by remember(supplier.id, supplier.email) { mutableStateOf(supplier.email) }
    var phone by remember(supplier.id, supplier.phone) { mutableStateOf(supplier.phone) }
    var address by remember(supplier.id, supplier.address) { mutableStateOf(supplier.address) }
    var paymentTerms by remember(supplier.id, supplier.paymentTerms) { mutableStateOf(supplier.paymentTerms) }
    var leadTimeDaysText by remember(supplier.id, supplier.leadTimeDays) { mutableStateOf(supplier.leadTimeDays.toString()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Edit Supplier Profile",
                style = CarefluxTheme.typography.headline,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Supplier / Company Name *") },
                    placeholder = { Text("e.g. Chi Pharmaceuticals Ltd") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_name_input")
                )

                OutlinedTextField(
                    value = contactPerson,
                    onValueChange = { contactPerson = it },
                    label = { Text("Contact Person") },
                    placeholder = { Text("e.g. Segun Adeyemi") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_contact_person_input")
                )

                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone Number") },
                    placeholder = { Text("e.g. +234 801 234 5678") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_phone_input")
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email Address") },
                    placeholder = { Text("e.g. orders@supplier.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_email_input")
                )

                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Warehouse / Depot Address") },
                    placeholder = { Text("e.g. Plot 12, Industrial Estate, Ikeja, Lagos") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_address_input")
                )

                OutlinedTextField(
                    value = paymentTerms,
                    onValueChange = { paymentTerms = it },
                    label = { Text("Payment Terms") },
                    placeholder = { Text("e.g. Net 30, Cash on Delivery") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_payment_terms_input")
                )

                OutlinedTextField(
                    value = leadTimeDaysText,
                    onValueChange = { leadTimeDaysText = it },
                    label = { Text("Standard Lead Time (Days)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_supplier_lead_time_input")
                )

                if (validationError != null) {
                    Text(
                        text = validationError ?: "",
                        style = CarefluxTheme.typography.bodySmall,
                        color = CarefluxTheme.colors.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.trim().isBlank()) {
                        validationError = "Supplier name cannot be blank."
                        return@TextButton
                    }
                    val leadDays = leadTimeDaysText.toIntOrNull() ?: -1
                    if (leadDays <= 0) {
                        validationError = "Lead time must be at least 1 day."
                        return@TextButton
                    }
                    validationError = null
                    onUpdateSupplier(
                        name.trim(),
                        contactPerson.trim(),
                        email.trim(),
                        phone.trim(),
                        address.trim(),
                        paymentTerms.trim(),
                        leadDays
                    )
                },
                modifier = Modifier.testTag("confirm_edit_supplier_button")
            ) {
                Text("Save Changes", fontWeight = FontWeight.Medium, color = CarefluxTheme.colors.primary)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_edit_supplier_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier.testTag("edit_supplier_dialog")
    )
}
