// The faults of a board: what breaks its rules, what is not joined, and what can not be made.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-board-connectivity"))
            api(project(":dittotrace-board-lengths"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
            implementation(project(":dittotrace-board-zones"))
        }
    }
}
