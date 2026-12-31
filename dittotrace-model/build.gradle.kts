// What boards and schematics share: tables of items, snapshots, undo and change events; ids, layers, names and values.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-geometry"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-work")) }
    }
}
