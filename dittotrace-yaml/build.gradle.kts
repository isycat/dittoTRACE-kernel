// The part of YAML that dittoTRACE's own files are written in, read straight from bytes, and the lines of words and numbers in it.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-model"))
            api(project(":dittotrace-syntax"))
        }
    }
}
