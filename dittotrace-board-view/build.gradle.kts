// What everything on a board covers, layer by layer: for drawing, for picking, and for the rules about distances.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-expressions"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
