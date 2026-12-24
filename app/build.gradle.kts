// El módulo de Android se compila sin el plugin de Google (dl.google.com no está
// disponible aquí): Kotlin compila contra sdk/android-34.jar y tools/build-apk.sh
// arma el APK con aapt2, dx, zipalign y apksigner.
plugins { kotlin("jvm") }

java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        freeCompilerArgs.addAll("-Xjdk-release=1.8", "-Xlambdas=class", "-Xsam-conversions=class", "-Xstring-concat=inline", "-Xno-param-assertions", "-Xno-call-assertions")
    }
}

dependencies {
    implementation(project(":core"))
    compileOnly(files(rootProject.file("sdk/android-34.jar")))
    testImplementation(kotlin("test"))
}

// Pruebas de la lógica de la app que no necesita Android (tamaños, revisión de imágenes, volúmenes).
tasks.test { useJUnitPlatform(); environment("LC_ALL", "C.UTF-8")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

// Herramientas para tools/check-android.sh (todas de Maven Central).
val proguardTool by configurations.creating
val snifferTool by configurations.creating
val apiSignature by configurations.creating
dependencies {
    proguardTool("com.guardsquare:proguard-base:7.10.0")
    snifferTool("org.codehaus.mojo:animal-sniffer:1.24")
    apiSignature("net.sf.androidscents.signature:android-api-level-21:5.0.1_r2@signature")
}

tasks.register("toolPaths") {
    val runtime = configurations.runtimeClasspath.get().filter { !it.path.contains("/build/libs/") && !it.path.endsWith("/build/classes/kotlin/main") }
    val out = layout.buildDirectory.file("tool-paths.sh")
    doLast {
        fun cp(c: Iterable<File>) = c.joinToString(":") { it.absolutePath }
        out.get().asFile.writeText(
            "RUNTIME='${runtime.joinToString(" ") { it.absolutePath }}'\n" +
            "PROGUARD='${cp(proguardTool)}'\n" +
            "SNIFFER='${cp(snifferTool)}'\n" +
            "SIGNATURE='${apiSignature.singleFile.absolutePath}'\n")
    }
}
