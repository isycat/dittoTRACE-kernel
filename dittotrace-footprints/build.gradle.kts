// What a footprint editor does: footprints from the dimensions of a part, rows of pads and outlines as a whole, and a check of the result.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            implementation(project(":dittotrace-board-view"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
