// What a project says about its board: the net classes, the settings of its rules, and the rule files beside it.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-files"))
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-expressions"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-outlinefont"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
