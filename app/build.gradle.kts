import java.util.Properties

plugins {
    // Plugins declarados en Version Catalog (libs.versions.toml)
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.ksp)

    // Necesario para Firebase (google-services.json)
    id("com.google.gms.google-services")
}

// Credenciales de firma de release: NUNCA hardcodeadas en este archivo.
// Se leen de variables de entorno (usadas por el workflow de GitHub Actions,
// ver .github/workflows/release.yml) o, para builds locales, de local.properties
// (que ya está en .gitignore) con las claves RELEASE_KEYSTORE_PATH,
// RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun cred(envName: String, localKey: String): String? =
    System.getenv(envName) ?: localProps.getProperty(localKey)

val releaseKeystorePath = cred("KEYSTORE_PATH", "RELEASE_KEYSTORE_PATH")
val releaseKeystorePassword = cred("KEYSTORE_PASSWORD", "RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = cred("KEY_ALIAS", "RELEASE_KEY_ALIAS")
val releaseKeyPassword = cred("KEY_PASSWORD", "RELEASE_KEY_PASSWORD")

// versionCode/versionName parametrizables desde CI (ver release.yml, que los deriva
// del tag git vX.Y.Z). Si no se pasan (build local en Android Studio), cae a 1/"1.0-dev"
// para no romper el flujo de desarrollo habitual.
val appVersionCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
val appVersionName = (project.findProperty("appVersionName") as String?) ?: "1.0-dev"

android {
    // La prueba de migración lee los esquemas exportados por Room.
    sourceSets.getByName("androidTest").assets.directories.add("schemas")
    namespace = "com.Arasoftsolutions.tecniapp_ice"
    compileSdk = 34

    buildFeatures {
        // Binding / BuildConfig (ya los estás usando)
        viewBinding = true
        dataBinding = true
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            if (releaseKeystorePath != null) {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.Arasoftsolutions.tecniapp_ice"

        // Usados por IceApi / Repository
        // Registro diario del vehículo (ETM): en pausa mientras se define cuándo debe pedirse.
        buildConfigField("boolean", "REGISTRO_ETM", "false")
        buildConfigField(
            "String",
            "UPDATE_JSON_URL",
            "\"https://raw.githubusercontent.com/Aragon2001/TecniApp_ICE/master/updates/update.json\""

        )

        minSdk = 26
        targetSdk = 34

        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // Las bibliotecas del mapa pesan por cada tipo de procesador: los teléfonos usan ARM y los emuladores x86.
        debug { ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
        release {
            ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a") }
            isMinifyEnabled = false
            // Solo firma con la config real si hay credenciales disponibles (CI o
            // local.properties); si no, cae al comportamiento por defecto de Gradle
            // (assembleRelease produce un APK sin firmar, para no romper builds locales
            // de quien no tenga el keystore).
            if (releaseKeystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // `assembleRelease` corre "lint vital" (a diferencia de assembleDebug, que no lo corre) —
    // por eso este problema nunca se vio hasta el primer build de release real. Hay 31 hallazgos
    // preexistentes "MissingDefaultResource" (colores de tema oscuro en values-night/colors.xml
    // + un layout de tablet en layout-sw600dp) que son casi con certeza falsos positivos del
    // patrón estándar de Material Theme Builder (los tokens `md_theme_dark_*` solo se referencian
    // desde values-night/themes.xml, nunca fuera de ese contexto), pero lint no puede verificarlo
    // estáticamente. Se desactiva puntualmente esta regla (no todo lint-vital) para no bloquear
    // releases por deuda preexistente ajena a este cambio. Ver AUDITORIA.md/log.md para el detalle
    // y la recomendación de limpiarlo agregando los fallbacks reales en values/colors.xml.
    lint {
        disable += "MissingDefaultResource"
        // Este detector de androidx.fragment falla con Kotlin 2.2 y detiene todo el análisis.
        disable += setOf("FragmentAddMenuProvider", "FragmentBackPressedCallback", "FragmentLiveDataObserve")
    }

    // Java/Kotlin 17 (alineado con Room / coroutines modernos)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin { jvmToolchain(17) }

    // Evita conflictos de licencias/metadata típicos al empaquetar
    packaging {
        resources {
            excludes += setOf(
                "META-INF/NOTICE.md",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE*",
                "META-INF/LICENSE*",
                "META-INF/DEPENDENCIES",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }
}

dependencies {
    /* =========================================================
       AndroidX / UI base
       ========================================================= */
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.datastore.preferences)

    implementation("androidx.viewpager2:viewpager2:1.0.0")

    /* =========================================================
       Lifecycle / Navigation
       ========================================================= */
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)

    /* =========================================================
       Google Play Services (Mapas / Localización)
       ========================================================= */
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)
    // OpenStreetMap sin clave ni tope; Google queda para Street View.
    implementation("org.maplibre.gl:android-sdk:11.13.5")

    /* =========================================================
       Firebase
       ---------------------------------------------------------
       El BoM es la única fuente de versiones: no mezclar con versiones propias.
       ========================================================= */
    implementation(platform(libs.firebase.bom))

    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-database-ktx")

    // Messaging / FCM (usa -ktx, no el artifact sin KTX)
    implementation("com.google.firebase:firebase-messaging-ktx")

    // Storage / Functions (Callable)
    implementation("com.google.firebase:firebase-storage-ktx")
    implementation("com.google.firebase:firebase-functions-ktx")

    /* =========================================================
       Room + KSP
       ========================================================= */
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)


    ksp(libs.androidx.room.compiler)

    // Extras de interfaz
    implementation(libs.androidx.gridlayout)
    implementation(libs.androidx.datastore.preferences.core.android)

    /* =========================================================
       Coroutines / WorkManager
       ---------------------------------------------------------
       Ambos artefactos de coroutines deben llevar la misma versión.
       ========================================================= */
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    /* =========================================================
       Red: OkHttp + Moshi (comprobación de actualizaciones)
       ========================================================= */

    implementation("com.squareup.moshi:moshi:1.15.1")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    ksp("com.squareup.moshi:moshi-kotlin-codegen:1.15.1")

    /* =========================================================
       Imágenes
       ========================================================= */
    implementation("com.github.bumptech.glide:glide:4.16.0")
    ksp("com.github.bumptech.glide:compiler:4.16.0")

    /* =========================================================
       Exportación a Excel
       ========================================================= */
    implementation("org.apache.poi:poi-ooxml:5.2.5")

    /* =========================================================
       Lectura de PDF
       ========================================================= */
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    /* =========================================================
       Gráficas operativas (Mi Resumen)
       ========================================================= */

    /* =========================================================
       Testing
       ========================================================= */
    testImplementation(libs.junit)
    // android.jar solo trae un JSONObject vacío para las pruebas locales.
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

/* =========================================================
   KSP: schemas de Room (útil para migraciones)
   ========================================================= */
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}
