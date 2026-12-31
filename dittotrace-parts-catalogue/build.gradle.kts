// Parts that a supplier sells: found, matched with what libraries have, and held against the parts of a design.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-library-search"))
            api(project(":dittotrace-parts-list"))
            implementation(project(":dittotrace-packing"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-schematic-files")) }
    }
}
