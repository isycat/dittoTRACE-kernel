// A whole project: its schematic, its boards, and all of their files, as a directory or as one file.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-project"))
            api(project(":dittotrace-board-sync"))
            api(project(":dittotrace-schematic-checks"))
            api(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-board-format"))
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-packing"))
            implementation(project(":dittotrace-schematic-format"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-checks"))
            implementation(project(":dittotrace-schematic-connectivity"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
