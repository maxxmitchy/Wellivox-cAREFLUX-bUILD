package com.careflux.backend.professional

import com.google.auth.oauth2.GoogleCredentials
import com.google.cloud.firestore.Firestore
import com.google.cloud.firestore.FirestoreOptions
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.cloud.FirestoreClient

/**
 * Single server-side boundary for the privileged Firebase Admin SDK.
 *
 * Production credentials are supplied through Application Default Credentials
 * (workload identity/service account).
 *
 * Local Firestore emulator use is selected only by FIRESTORE_EMULATOR_HOST
 * and never by client-provided request data.
 */
object FirebaseAdminFirestore {
    private const val FIRESTORE_EMULATOR_HOST_ENV = "FIRESTORE_EMULATOR_HOST"

    @Volatile
    private var cached: Firestore? = null

    @Synchronized
    fun get(): Firestore {
        cached?.let { return it }

        val emulatorHost = System.getenv(FIRESTORE_EMULATOR_HOST_ENV)
            ?.takeIf { it.isNotBlank() }

        val firestore = if (emulatorHost != null) {
            FirestoreOptions.newBuilder()
                .setEmulatorHost(emulatorHost)
                .setProjectId(firebaseProjectId() ?: "demo-no-project")
                .setCredentials(FirestoreOptions.EmulatorCredentials())
                .build()
                .service
        } else {
            val app = FirebaseApp.getApps().firstOrNull()
                ?: FirebaseApp.initializeApp(
                    FirebaseOptions.builder()
                        .setCredentials(GoogleCredentials.getApplicationDefault())
                        .apply {
                            firebaseProjectId()?.let(::setProjectId)
                        }
                        .build()
                )
                ?: throw IllegalStateException(
                    "Unable to initialize Firebase Admin SDK."
                )

            FirestoreClient.getFirestore(app)
        }

        return firestore.also { cached = it }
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
