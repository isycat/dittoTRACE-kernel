// Boards in dittoTRACE's own format: the board file, the footprint files it names, and the filled copper that is kept apart from it.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-drawing-format"))
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-packing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
