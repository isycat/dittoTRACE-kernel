// What projects and boards are set to in dittoTRACE's own format, held here in the form that KiCad's project files have.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing-format"))
            api(project(":dittotrace-files"))
            implementation(project(":dittotrace-board-rules"))
            implementation(project(":dittotrace-nets"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-testkit"))
            implementation(project(":dittotrace-board-project"))
            implementation(project(":dittotrace-schematic-checks"))
            implementation(project(":dittotrace-schematic-files"))
        }
    }
}
