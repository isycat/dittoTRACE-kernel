import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8EnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8Plugin
import org.jlleitschuh.gradle.ktlint.KtlintExtension

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

/** Every module's tests on Linux native, the target whose speed is measured against KiCad's. */
val nativeTests by tasks.registering {
    group = "verification"
    description = "Runs every module's tests on Linux native."
}

val jvmTests by tasks.registering {
    group = "verification"
    description = "Runs every module's tests on the JVM."
}

/** The common tests in V8, Chrome's JavaScript engine, on its own: no Node, npm or Yarn. */
val wasmTests by tasks.registering {
    group = "verification"
    description = "Runs every module's tests in Wasm on V8."
}

val lint by tasks.registering {
    group = "verification"
    description = "Runs ktlint and detekt on every module."
}

/** Tools Kotlin downloads for the build, kept in its own folder rather than the machine's Gradle home. */
val tools = layout.buildDirectory.dir("tools")

/** How long a test task runs before it is taken as hung: a guard that never decides a pass. */
val testTaskHungAfter: java.time.Duration = java.time.Duration.ofHours(1)

val detektSources = listOf("commonMain", "commonTest", "jvmMain", "jvmTest", "nativeMain", "wasmJsMain").map { "src/$it/kotlin" }

subprojects {
    apply(plugin = "org.jetbrains.kotlin.multiplatform")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    configure<KotlinMultiplatformExtension> {
        jvmToolchain(rootProject.libs.versions.jdk.get().toInt())
        jvm()
        linuxX64()
        linuxArm64()
        mingwX64()
        macosArm64()
        @OptIn(ExperimentalWasmDsl::class)
        wasmJs { d8() }
        sourceSets.commonTest.dependencies {
            implementation(kotlin("test"))
            if (name != "dittotrace-testkit") implementation(project(":dittotrace-testkit"))
        }
    }

    configure<KtlintExtension> {
        version.set(rootProject.libs.versions.ktlint)
        coloredOutput.set(false)
    }
    configure<DetektExtension> {
        buildUponDefaultConfig = true
        parallel = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        source.from(detektSources)
    }
    // detekt must run on the Kotlin compiler it was built with.
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(io.gitlab.arturbosch.detekt.getSupportedKotlinVersion())
            }
        }
    }
    // detekt 1.23 reads class files no newer than JVM 22, the newest its Kotlin compiler knows.
    tasks.withType<Detekt>().configureEach { jvmTarget = "22" }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        maxHeapSize = "2g"
    }
    tasks.withType<AbstractTestTask>().configureEach {
        timeout.set(testTaskHungAfter)
        testLogging {
            events("failed")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    plugins.withType<D8Plugin> { the<D8EnvSpec>().installationDirectory.set(tools.map { it.dir("d8") }) }
    @OptIn(ExperimentalWasmDsl::class)
    plugins.withType<BinaryenPlugin> { the<BinaryenEnvSpec>().installationDirectory.set(tools.map { it.dir("binaryen") }) }

    nativeTests { dependsOn(tasks.matching { it.name == "linuxX64Test" }) }
    jvmTests { dependsOn(tasks.matching { it.name == "jvmTest" }) }
    wasmTests { dependsOn(tasks.matching { it.name == "wasmJsD8Test" }) }
    lint { dependsOn(tasks.matching { it.name == "ktlintCheck" || it.name == "detekt" }) }
}
