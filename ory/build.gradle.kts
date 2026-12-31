import kotlinx.validation.KotlinApiBuildTask
import kotlinx.validation.KotlinApiCompareTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.binary.compatibility.validator)
    `maven-publish`
}

group = "sh.ory"
version = "0.2.0"

android {
    namespace = "sh.ory.oryclient"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        aarMetadata {
            minCompileSdk = 35
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
            withJavadocJar()
        }
    }
}

extensions.configure(KotlinAndroidProjectExtension::class.java) {
    explicitApi()
    coreLibrariesVersion = "2.2.21"
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
    }
}

// Generates the version as an internal constant to keep it out of the library's public API.
abstract class GenerateClientVersion : DefaultTask() {
    @get:Input
    abstract val clientVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val file = outputDirectory.file("sh/ory/oryclient/internal/network/ClientVersion.kt").get().asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            |package sh.ory.oryclient.internal.network
            |
            |internal const val CLIENT_VERSION: String = "${clientVersion.get()}"
            |
            """.trimMargin(),
        )
    }
}

val generateClientVersion = tasks.register<GenerateClientVersion>("generateClientVersion") {
    clientVersion.set(project.version.toString())
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(generateClientVersion, GenerateClientVersion::outputDirectory)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    api(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.bouncycastle.bcprov)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)
    testImplementation(libs.okhttp.tls)

    androidTestImplementation(libs.kotlin.test.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "ory-android"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Ory Client for Android")
                description.set("Headless Kotlin client for Ory identity in Android apps: self-service flows and device authentication.")
                url.set("https://github.com/ory/client-kotlin")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("ory")
                        name.set("Ory Corp")
                        url.set("https://www.ory.com")
                    }
                }
                scm {
                    url.set("https://github.com/ory/client-kotlin")
                    connection.set("scm:git:https://github.com/ory/client-kotlin.git")
                }
            }
        }
    }
    repositories {
        maven {
            name = "local"
            url = uri(layout.buildDirectory.dir("repo"))
        }
    }
}

// The Kotlin Gradle plugin's own abiValidation does not support AGP's built-in Kotlin
// until KT-83410 ships, so the validator's tasks are wired to the release compilation here.
val apiDumpFile = layout.projectDirectory.file("api/ory.api")

val apiBuild = tasks.register<KotlinApiBuildTask>("apiBuild") {
    inputClassesDirs.from(tasks.named<KotlinCompile>("compileReleaseKotlin").flatMap { it.destinationDirectory })
    outputApiFile.set(layout.buildDirectory.file("api/ory.api"))
    runtimeClasspath.from(configurations.named("bcv-rt-jvm-cp-resolver"))
}

val apiCheck = tasks.register<KotlinApiCompareTask>("apiCheck") {
    projectApiFile.set(apiDumpFile)
    generatedApiFile.set(apiBuild.flatMap { it.outputApiFile })
}

tasks.register<Copy>("apiDump") {
    from(apiBuild.flatMap { it.outputApiFile })
    into(apiDumpFile.asFile.parentFile)
}

tasks.named("check") { dependsOn(apiCheck) }
