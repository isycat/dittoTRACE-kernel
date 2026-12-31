// The rules a board has to follow: their language, those that follow from the setup and the net classes, and what they come to.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-view"))
            api(project(":dittotrace-board-connectivity"))
            api(project(":dittotrace-nets"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
