// What a point that is moved on a board snaps to: the items of the board, its grids, and guides through them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-view"))
            api(project(":dittotrace-snapping"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
        }
    }
}
