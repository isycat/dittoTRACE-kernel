// Netlists written as other programs read them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-netlist"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
            implementation(project(":dittotrace-work"))
        }
    }
}
