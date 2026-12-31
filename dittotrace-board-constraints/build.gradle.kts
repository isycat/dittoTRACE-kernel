// Constraints between the shapes of a board: their system of relations, dragging what they hold and finding what is wrong with them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-snapping"))
            implementation(project(":dittotrace-solver"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-editing"))
        }
    }
}
