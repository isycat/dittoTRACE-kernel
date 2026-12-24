// The parts of a schematic with the nets between their pads: what a board is made from.
kotlin {
    sourceSets {
        commonMain.dependencies { api(project(":dittotrace-schematic-connectivity")) }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
