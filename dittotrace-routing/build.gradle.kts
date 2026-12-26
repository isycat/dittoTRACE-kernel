// Routing: tracks drawn, dragged, shoved and tuned among the things on a board.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-board-connectivity"))
            api(project(":dittotrace-board-lengths"))
            api(project(":dittotrace-board-view"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
        }
    }
}
