plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass.set("com.careflux.backend.CarefluxBackendApplicationKt")
}

tasks.register<JavaExec>("migrateFirestorePharmacyIdentity") {
    group = "careflux-migrations"
    description = "Create explicit pharmacy resources for legacy Firestore branches."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.careflux.backend.migration.FirestorePharmacyIdentityMigrationKt")
}

kotlin {
    jvmToolchain(17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.okhttp)
    implementation(libs.logging.interceptor)
    implementation(libs.moshi.kotlin)
    implementation("com.google.firebase:firebase-admin:9.11.0")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp)
    testImplementation(libs.ktor.server.test.host)
    // Test-only logging so Ktor/Netty server exceptions are visible during integration diagnostics.
    testRuntimeOnly("org.slf4j:slf4j-simple:2.0.13")
}
