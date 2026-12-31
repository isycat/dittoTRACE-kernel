// Edits of a board that are more than changing an item.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
        }
    }
}
