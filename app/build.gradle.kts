plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

abstract class VerifyRoomSchemaExport : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val schemaFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun verify() {
        val schema = schemaFile.get().asFile
        check(schema.length() > 0L) { "Room schema export is empty: ${schema.absolutePath}" }
        check(schema.readText().contains("\"version\": 1")) {
            "Room schema export does not contain database version 1: ${schema.absolutePath}"
        }
    }
}

val roomSchemaDirectory = layout.projectDirectory.dir("schemas")

ksp {
    arg("room.schemaLocation", roomSchemaDirectory.asFile.absolutePath)
}

android {
    namespace = "com.alpha.repairaudit"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.alpha.repairaudit"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
}

tasks.register<VerifyRoomSchemaExport>("verifyRoomSchemaExport") {
    group = "verification"
    description = "Verifies Room KSP generated the committed version-1 schema."
    dependsOn("kspDebugKotlin")
    schemaFile.set(
        roomSchemaDirectory.file("com.alpha.repairaudit.data.local.AppDatabase/1.json")
    )
}

tasks.named("check") {
    dependsOn("verifyRoomSchemaExport")
}
