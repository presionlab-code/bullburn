import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { kotlin("jvm") }

// Núcleo sin Android: USB por SCSI, escritura cruda, FAT32, UDF, WIM y DMG.
// Se compila para Java 8 y con la API de Java 8 para que corra en Android 5.0 (API 21).
java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        freeCompilerArgs.addAll("-Xjdk-release=1.8", "-Xlambdas=class", "-Xsam-conversions=class", "-Xstring-concat=inline")
    }
}
dependencies {
    implementation("org.apache.commons:commons-compress:1.25.0")
    implementation("org.tukaani:xz:1.9")
    testImplementation(kotlin("test"))
}
tasks.test { useJUnitPlatform()
    environment("LC_ALL", "C.UTF-8"); maxHeapSize = "2g"; testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
