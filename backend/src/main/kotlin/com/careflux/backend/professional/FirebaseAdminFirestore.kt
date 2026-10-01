package com.careflux.backend.professional

import com.careflux.backend.config.BackendServerConfig
import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.cloud.FirestoreClient
import com.google.cloud.firestore.Firestore

/**
 * Single server-side boundary for the privileged Firebase Admin SDK.
 *
 * Production credentials are supplied through Application Default Credentials
 * (workload identity/service account). Local emulator use is selected by
 * FIRESTORE_EMULATOR_HOST and never by client-provided request data.
 */
object FirebaseAdminFirestore {
    @Volatile
    private var cached: Firestore? = null

    @Synchronized
    fun get(): Firestore {
        cached?.let { return it }

        val app = FirebaseApp.getApps().firstOrNull()
            ?: FirebaseApp.initializeApp(
                FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.getApplicationDefault())
                    .apply {
                        firebaseProjectId()?.let(::setProjectId)
                    }
                    .build()
            )
            ?: throw IllegalStateException("Unable to initialize Firebase Admin SDK.")

        return FirestoreClient.getFirestore(app).also { cached = it }
    }

    @Synchronized
    fun resetForTesting() {
        cached = null
    }

    private fun firebaseProjectId(): String? =
        System.getenv("CAREFLUX_FIREBASE_PROJECT_ID")?.takeIf { it.isNotBlank() }
            ?: System.getenv("GCLOUD_PROJECT")?.takeIf { it.isNotBlank() }
            ?: System.getenv("GOOGLE_CLOUD_PROJECT")?.takeIf { it.isNotBlank() }
}
