import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // Déclaré ici, avant les tâches de test : sinon le réglage JaCoCo plus bas n'a aucun effet.
    jacoco
}

// Les rapports de crash passent par Firebase, qui demande un projet et son fichier google-services.json. Sans ce fichier,
// l'app se compile sans Firebase du tout : elle n'a alors aucun accès à Internet.
val crashlytics = file("google-services.json").exists()
if (crashlytics) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    apply(plugin = libs.plugins.firebase.crashlytics.get().pluginId)
}

android {
    namespace = "be.elbejjati.camera"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "be.elbejjati.camera"
        // Le téléphone visé est sorti sous Android 16. La publication ouvrira l'app à d'autres versions (M9).
        minSdk = 36
        targetSdk = 37
        versionCode = 4
        versionName = "0.2.0-essai1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // LiteRT pèse lourd : seulement les processeurs des téléphones actuels et de l'émulateur.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        // Clé des versions de test, gardée dans le dépôt : chaque APK s'installe par-dessus le précédent. La version publiée
        // aura sa propre clé, hors du dépôt.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            enableUnitTestCoverage = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDir(if (crashlytics) "src/crashlytics/java" else "src/nocrashlytics/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Dernière version LTS : celle que Gradle choisit seul ne connaît pas encore Android 16.
    ndkVersion = "30.0.16248370"

    // Le moteur d'assemblage du mode Auto est en C++ : sur douze millions de pixels et dix images, Kotlin serait trop lent.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Langues proposées dans les réglages Android : déduites des dossiers values-xx.
        generateLocaleConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        animationsDisabled = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "3g"
    // Les classes chargées par Robolectric n'ont pas d'emplacement connu de JaCoCo : sans ce réglage, les écrans et le
    // ViewModel ne seraient pas comptés.
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
    testLogging {
        events("skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.datastore)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.litert)
    implementation(libs.zxing.core)
    constraints { implementation(libs.guava) }

    // MVVM + Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    if (crashlytics) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.crashlytics)
    }

    debugImplementation(libs.compose.ui.test.manifest)

    // Tests sur la JVM : unitaires, spécification, et écrans rendus par Robolectric
    testImplementation(composeBom)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)

    // Test end-to-end : de vraies photos, sur les caméras d'un émulateur
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.compose.ui.test.junit4)
}
