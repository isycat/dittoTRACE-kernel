// Finds places on a board for footprints that have none yet.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-work"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
        }
    }
}
