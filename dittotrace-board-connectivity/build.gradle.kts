// What the copper of a board joins, and what is still to be routed.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-board-files")) }
    }
}
