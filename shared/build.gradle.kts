import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val composeVersion = "1.13.0"

kotlin {
    android {
        namespace = "com.oakamil.olive.shared"
        compileSdk {
            version = release(37) {
                minorApiLevel = 1
            }
        }
        minSdk = 29

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }

        androidResources {
            enable = true
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.compilations.getByName("main").cinterops {
            create("olivebridge") {
                defFile(project.file("src/nativeInterop/cinterop/olivebridge.def"))
                includeDirs(project.file("src/nativeInterop/cinterop/include"))
            }
        }
        iosTarget.binaries.framework(listOf(NativeBuildType.RELEASE)) {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
            implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
            implementation("org.jetbrains.compose.material3:material3:$composeVersion")
            implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
            implementation("org.jetbrains.compose.ui:ui:$composeVersion")
            api("org.jetbrains.compose.components:components-resources:$composeVersion")
            implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
        }

        androidMain.dependencies {
            implementation("androidx.core:core-ktx:1.20.0")
            implementation("androidx.activity:activity-compose:1.13.1")
        }


        iosMain.dependencies {
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.oakamil.olive"
}

tasks.matching { it.name.startsWith("cinterop") }.configureEach {
    mustRunAfter(tasks.matching { it.name.startsWith("syncComposeResources") })
}

