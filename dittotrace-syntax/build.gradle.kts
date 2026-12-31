// The bracketed syntax of KiCad's files, bytes to tokens and back, and the exact reading and writing of its numbers.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-maths"))
        }
    }
}
