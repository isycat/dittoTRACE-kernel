// Keeping a board and its schematic in step: what differs between them, and changes carried from one to the other.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-checks"))
            api(project(":dittotrace-board-editing"))
            api(project(":dittotrace-netlist"))
            api(project(":dittotrace-schematic-editing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-format"))
            implementation(project(":dittotrace-board-project"))
            implementation(project(":dittotrace-netlist-files"))
            implementation(project(":dittotrace-schematic-files"))
        }
    }
}
