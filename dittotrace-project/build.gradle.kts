// A whole project: its schematic, its boards, and all of their files, as a directory or as one file.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-project"))
            api(project(":dittotrace-board-sync"))
            api(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-packing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-connectivity"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
