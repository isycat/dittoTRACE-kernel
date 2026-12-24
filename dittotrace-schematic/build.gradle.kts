// The schematic: its items, its symbols, and the sheets they are on.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-geometry"))
            api(project(":dittotrace-model"))
            implementation(project(":dittotrace-maths"))
        }
    }
}
