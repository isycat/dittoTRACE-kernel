// What the files of boards and sheets have in common in dittoTRACE's own format: lines, figures, texts, paper and the files they name.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-yaml"))
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-packing"))
            api(project(":dittotrace-syntax"))
        }
    }
}
