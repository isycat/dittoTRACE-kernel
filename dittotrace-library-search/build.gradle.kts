// One search over all symbols, footprints and finished blocks that a design can use.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic"))
            api(project(":dittotrace-board"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
