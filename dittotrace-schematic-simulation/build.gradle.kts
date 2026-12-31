// The circuit that a schematic describes, for a circuit simulator.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-netlist"))
            api(project(":dittotrace-simulation"))
            implementation(project(":dittotrace-packing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
