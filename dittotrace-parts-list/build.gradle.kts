// The parts of a schematic as a list to buy and fit them by.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic"))
            api(project(":dittotrace-files"))
            implementation(project(":dittotrace-packing"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-schematic-files")) }
    }
}
