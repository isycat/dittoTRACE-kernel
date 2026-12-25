// Edits of a board that are more than changing an item.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-board-connectivity"))
            api(project(":dittotrace-board-view"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
        }
    }
}
