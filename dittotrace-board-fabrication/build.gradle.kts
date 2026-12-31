// The files a board is made from: Gerber, drill and placement files.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-gerber"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-board-connectivity"))
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-pdf"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-packing"))
            implementation(project(":dittotrace-step"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
        }
    }
}
