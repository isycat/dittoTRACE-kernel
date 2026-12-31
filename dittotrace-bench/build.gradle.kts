// Times the kernel on KiCad's own designs, on every target: what users wait for, one operation at a time.
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

kotlin {
    targets.withType<KotlinNativeTarget> { binaries.executable { entryPoint = "dittotrace.bench.nativeMain" } }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { binaries.executable() }
    sourceSets.commonMain.dependencies {
        implementation(project(":dittotrace-autorouting"))
        implementation(project(":dittotrace-board-checks"))
        implementation(project(":dittotrace-board-connectivity"))
        implementation(project(":dittotrace-board-fabrication"))
        implementation(project(":dittotrace-board-files"))
        implementation(project(":dittotrace-board-sync"))
        implementation(project(":dittotrace-board-format"))
        implementation(project(":dittotrace-board-project"))
        implementation(project(":dittotrace-board-zones"))
        implementation(project(":dittotrace-netlist-files"))
        implementation(project(":dittotrace-packing"))
        implementation(project(":dittotrace-parts-list"))
        implementation(project(":dittotrace-project"))
        implementation(project(":dittotrace-schematic-checks"))
        implementation(project(":dittotrace-schematic-files"))
        implementation(project(":dittotrace-schematic-pdf"))
        implementation(project(":dittotrace-testkit"))
    }
}

/**
 * Times everything on the JVM: `gradlew :dittotrace-bench:jvmBench`. Kotlin's own `runReleaseExecutableLinuxX64` and
 * `wasmJsD8ProductionRun` do so for the others.
 */
val jvmBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times the kernel's operations on the JVM."
    val main = kotlin.jvm().compilations["main"]
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass = "dittotrace.bench.BenchmarksKt"
    args(providers.gradleProperty("bench").orNull?.split(",").orEmpty())
    // `-PbenchJvmArgs=...` passes options, as for a flight recording to profile with.
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "6g"
}

/** Writes what the kernel makes of designs of KiCad's: `tools/compare-with-kicad.py` runs it with `-Presults=<folder>,<list of designs>`. */
val jvmResults by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Writes the kernel's results on KiCad's designs."
    val main = kotlin.jvm().compilations["main"]
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass = "dittotrace.bench.Results"
    args(providers.gradleProperty("results").orNull?.split(",").orEmpty())
    maxHeapSize = "5g"
}

/** Writes the files that designs are made from, with `-Presults=<folder>,<list of designs>` too. */
val jvmExports by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Writes the kernel's manufacturing files of KiCad's designs."
    val main = kotlin.jvm().compilations["main"]
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass = "dittotrace.bench.Exports"
    args(providers.gradleProperty("results").orNull?.split(",").orEmpty())
    maxHeapSize = "5g"
}
