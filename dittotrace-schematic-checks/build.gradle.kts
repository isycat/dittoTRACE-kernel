// The checks of a schematic: what is wired wrongly in it, and what its symbols and texts lack.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic-connectivity"))
            api(project(":dittotrace-schematic-simulation"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
