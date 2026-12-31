// Tracks for all nets of a board, or for those that are chosen, found by itself.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-checks"))
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-routing"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-board-connectivity"))
            implementation(project(":dittotrace-board-editing"))
            implementation(project(":dittotrace-board-lengths"))
            implementation(project(":dittotrace-board-view"))
            implementation(project(":dittotrace-board-zones"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
        }
    }
}
