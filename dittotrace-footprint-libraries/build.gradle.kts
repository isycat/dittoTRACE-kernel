// Folders of footprints: what is in them, and what of their files an edit changes.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-files"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-testkit"))
        }
    }
}
