// What a point that is moved on a sheet snaps to: pins, wires and shapes, the grid, and guides through them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic-view"))
            api(project(":dittotrace-snapping"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
        }
    }
}
