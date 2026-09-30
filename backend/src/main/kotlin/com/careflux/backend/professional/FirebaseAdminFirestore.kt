package com.careflux.backend.professional

import com.careflux.backend.config.BackendServerConfig
import com.google.auth.oauth2.GoogleCredentials
import com.google.cloud.firestore.Firestore
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.cloud.FirestoreClient

/**
 * Lazily creates the privileged Firestore client used by server-side inventory
 * authority. Authentication is supplied by Application Default Credentials
 * (GOOGLE_APPLICATION_CREDENTIALS, workload identity, or the hosting platform).
 *
 * The client is deliberately isolated behind this factory so the inventory
 * authority can later be replaced by PostgreSQL without changing workflow code.
 */
object FirebaseAdminFirestore {

    @Volatile
    private var cached: Firestore? = null

    fun get(): Firestore {
        cached?.let { return it }

        synchronized(this) {
            cached?.let { return it }

            val app = FirebaseApp.getApps().firstOrNull()
                ?: FirebaseApp.initializeApp(
                    FirebaseOptions.builder()
                        .setCredentials(GoogleCredentials.getApplicationDefault())
                        .apply {
                            BackendServerConfig.FIREBASE_PROJECT_ID
                                .trim()
                                .takeIf { it.isNotBlank() }
                                ?.let { setProjectId(it) }
                        }
                        .build()
                )
                ?: throw IllegalStateException("Unable to initialize Firebase Admin SDK.")

            return FirestoreClient.getFirestore(app).also { cached = it }
        }
    }

    @Synchronized
    fun resetForTesting() {
        cached = null
    }
}
