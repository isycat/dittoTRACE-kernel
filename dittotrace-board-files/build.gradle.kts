// KiCad's board and footprint files, read and written.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-files"))
            implementation(project(":dittotrace-board-view"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-testkit")) }
    }
}
