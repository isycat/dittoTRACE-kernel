// What the tests of every module share: comparing numbers, and reading KiCad's test files. Nothing that ships uses it.
abstract class FetchKicadData : DefaultTask() {
    @get:Input
    abstract val commit: Property<String>

    @get:OutputDirectory
    abstract val target: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun fetch() {
        val directory = target.get().asFile
        fun git(vararg arguments: String) = exec.exec { commandLine(listOf("git", "-C", directory.path) + arguments) }
        git("init", "--quiet")
        git("sparse-checkout", "set", "qa/data", "qa/resources", "demos", "thirdparty/libwmf/fonts")
        git("fetch", "--quiet", "--depth=1", "--filter=blob:none", "https://gitlab.com/kicad/code/kicad.git", commit.get())
        git("checkout", "--quiet", "--force", "FETCH_HEAD")
    }
}

abstract class WriteDataLocation : DefaultTask() {
    @get:Input
    abstract val location: Property<String>

    @get:OutputDirectory
    abstract val target: DirectoryProperty

    @TaskAction
    fun write() {
        val file = target.file("dittotrace/testkit/DataLocation.kt").get().asFile
        file.parentFile.mkdirs()
        file.writeText("package dittotrace.testkit\n\ninternal const val KICAD_DIRECTORY: String = \"${location.get()}\"\n")
    }
}

// KiCad's own checkout can stand in for the fetched files: -Pkicad.checkout=<directory>.
val checkout = providers.gradleProperty("kicad.checkout")
val fetched = rootProject.layout.buildDirectory.dir("kicad")
val pin = providers.fileContents(rootProject.layout.projectDirectory.file("upstream/PIN")).asText.map { it.trim() }

val fetchKicadData by tasks.registering(FetchKicadData::class) {
    group = "verification"
    description = "Fetches KiCad's test files and demo projects at the pinned commit."
    commit = pin
    target = fetched
}

val writeDataLocation by tasks.registering(WriteDataLocation::class) {
    if (!checkout.isPresent) dependsOn(fetchKicadData)
    location = checkout.orElse(fetched.map { it.asFile.invariantSeparatorsPath })
    target = layout.buildDirectory.dir("generated/dataLocation")
}

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir(writeDataLocation.flatMap { it.target })
            dependencies { api(kotlin("test")) }
        }
        jvmMain.dependencies { implementation(kotlin("reflect")) }
    }
}
