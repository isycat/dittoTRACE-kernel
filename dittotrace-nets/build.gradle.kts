// Nets by name: the buses that names spell out, and the classes that rules and drawings go by.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-model"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-work")) }
    }
}
