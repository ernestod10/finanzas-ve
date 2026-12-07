import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.compose.multiplatform)
}

/** Recursos compartidos (logos de entidades) accesibles desde commonMain. */
compose.resources {
    publicResClass = true
    packageOfResClass = "dev.tubolsillo.app.resources"
}

/**
 * Módulo compartido TuBolsillo (migración KMP).
 * M2: Room KMP (2.8.2 + sqlite-bundled) y Koin en commonMain; Retrofit,
 * kotlin-csv y SecretStore siguen temporalmente en androidMain (M3/M4/M7).
 */
kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // Solo Android: no hay targets iOS ni framework "Shared". El código de
    // commonMain sigue compartido para no mezclar la UI con el host.

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.okio)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
            implementation(libs.datastore.preferences)
            implementation(libs.koin.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.ktor.client.logging)

            // Compose Multiplatform + UI común (Android e iOS).
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.material.icons.extended)
            implementation(libs.navigation.compose.kmp)
            implementation(libs.lifecycle.viewmodel.compose.kmp)
            implementation(libs.lifecycle.runtime.compose.kmp)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.koin.compose.viewmodel.navigation)
        }
        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.security.crypto)
            // Cifrado de la base (SQLCipher) y API androidx.sqlite compatible
            // con la que declara sqlcipher-android.
            implementation(libs.sqlcipher.android)
            implementation(libs.sqlite.core)
            implementation(libs.androidx.core.ktx)
            implementation(libs.koin.android)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.documentfile)
            // OCR de facturas, 100% en el teléfono (modelo incluido en el APK).
            implementation(libs.mlkit.text.recognition)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.ktor.client.mock)
        }
        androidUnitTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.room.testing)
            // Los unit tests corren en la JVM: el driver "bundled" del target
            // Android trae .so de Android, así que se pide explícitamente el
            // artefacto JVM para poder abrir SQLite en memoria y probar las
            // migraciones sin emulador. La versión acompaña a la que resuelve
            // Room (2.6.x), que ya implementa SQLiteConnection.inTransaction.
            implementation("androidx.sqlite:sqlite-bundled-jvm:2.6.1")
        }
    }
}

// Compilador de Room: el plugin androidx.room gestiona el metadata común,
// pero el target Android necesita el procesador KSP explícito.
dependencies {
    add("kspCommonMainMetadata", libs.room.compiler)
    add("kspAndroid", libs.room.compiler)
}

room {
    schemaDirectory("$projectDir/schemas")
}

android {
    namespace = "dev.tubolsillo.app.shared"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // Los tests de Room abren SQLite en memoria con BundledSQLiteDriver y
        // un ContextWrapper vacío: el driver no toca el Context, pero el jar
        // "mockable" de Android devuelve valores por defecto en vez de lanzar.
        unitTests.isReturnDefaultValues = true
    }
}
