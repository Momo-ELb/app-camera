// App caméra : « app » est l'app elle-même, « diagnostic » l'outil de mesure de M0.

buildscript {
    dependencies {
        // AGP 9 compile le Kotlin lui-même (built-in Kotlin) : on fixe ici la version du Kotlin Gradle plugin.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.sonarqube)
}

// SonarQube Community tourne sur le runner GitHub le temps de l'analyse (.github/scripts/sonar_server.sh) :
// ni compte ni jeton à garder, l'adresse et le jeton jetable viennent de l'environnement de la CI.
sonar {
    properties {
        property("sonar.projectKey", "app-camera")
        property("sonar.projectName", "App caméra")
        property("sonar.sourceEncoding", "UTF-8")
    }
}
project(":app") {
    sonar {
        setAndroidVariant("debug")
        properties {
            property("sonar.coverage.jacoco.xmlReportPaths", "build/reports/coverage/test/debug/report.xml")
            property("sonar.androidLint.reportPaths", "build/reports/lint-results-debug.xml")
            // Ce qui pilote la vraie caméra et les vrais capteurs : le test end-to-end sur émulateur l'exécute en entier, ce
            // que JaCoCo ne mesure pas ici. Tout le reste est couvert par les tests JVM.
            property(
                "sonar.coverage.exclusions",
                listOf(
                    "Camera2Engine", "CameraOpener", "CameraCatalog", "CameraSpec", "Shooter", "Streams", "Requests", "Reading", "BurstRun", "Watchman", "Lookouts",
                    "Darkroom", "Fusion", "RawBurst", "Surveyor",
                )
                    .joinToString(",") { "src/main/java/**/engine/$it.kt" } +
                    listOf("PhotoStore", "MotionSource", "PlaceSource", "Feedback").joinToString("") { ",src/main/java/**/data/$it.kt" } +
                    ",src/androidTest/**",
            )
            // Le même texte dans plusieurs langues n'est pas du code dupliqué.
            property("sonar.cpd.exclusions", "**/res/values*/**")
        }
    }
}
project(":diagnostic") {
    sonar {
        setAndroidVariant("debug")
        properties {
            property("sonar.coverage.jacoco.xmlReportPaths", "build/reports/coverage/test/debug/report.xml")
            property("sonar.androidLint.reportPaths", "build/reports/lint-results-debug.xml")
            // Ces dossiers pilotent une vraie caméra : le test end-to-end sur émulateur les exécute en entier, ce que JaCoCo
            // ne mesure pas ici. Tout le reste est couvert par les tests JVM.
            property("sonar.coverage.exclusions", "src/main/java/**/camera/diagnostic/camera/**,src/main/java/**/probes/**,src/androidTest/**")
            // Le même texte dans plusieurs langues n'est pas du code dupliqué.
            property("sonar.cpd.exclusions", "**/res/values*/**")
        }
    }
}
