// Fixes for faults: what a click can do about what the checks of a board find.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-checks"))
            implementation(project(":dittotrace-board-editing"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-board-zones"))
            implementation(project(":dittotrace-routing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-expressions"))
        }
    }
}
