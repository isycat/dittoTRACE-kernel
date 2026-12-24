// How far, and how long, signals go along the tracks and through the vias of a board.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-board-connectivity"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
        }
    }
}
