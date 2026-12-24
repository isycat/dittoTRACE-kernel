// Simulation models of parts and the SPICE libraries that hold them. The parameters of the 27 kinds of device that ngspice
// models with equations are in src/devices/parameters.tsv: a line with = starts a device.
abstract class WriteDevices : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val parameters: RegularFileProperty

    @get:OutputDirectory
    abstract val target: DirectoryProperty

    @TaskAction
    fun write() {
        val devices = parameters.get().asFile.readText().removePrefix("=\t").split("\n=\t")
        val text =
            StringBuilder(
                "package dittotrace.simulation\n\n/** For each device its name, its pins and what it is, then a line for each parameter. */\n",
            )
        text.append("internal val DEVICES: Array<Array<String>> = arrayOf(\n")
        for (device in devices) {
            text.append("    arrayOf(\n")
            for (lines in device.trimEnd('\n').split('\n').chunked(LINES_IN_STRING)) {
                text.append("        \"").append(
                    lines.joinToString("\\n") {
                        it.replace("\"", "\\\"").replace("\t", "\\t")
                    },
                ).append("\",\n")
            }
            text.append("    ),\n")
        }
        text.append(")\n")
        val file = target.file("dittotrace/simulation/Devices.kt").get().asFile
        file.parentFile.mkdirs()
        file.writeText(text.toString())
    }

    private companion object {
        const val LINES_IN_STRING = 256
    }
}

val writeDevices by tasks.registering(WriteDevices::class) {
    parameters = layout.projectDirectory.file("src/devices/parameters.tsv")
    target = layout.buildDirectory.dir("generated/devices")
}

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir(writeDevices.flatMap { it.target })
            dependencies {
                implementation(project(":dittotrace-model"))
                implementation(project(":dittotrace-syntax"))
            }
        }
    }
}
