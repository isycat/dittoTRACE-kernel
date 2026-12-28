// All files that a design is made from, as one set.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-fabrication"))
            api(project(":dittotrace-parts-list"))
            api(project(":dittotrace-schematic-pdf"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-packing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
            implementation(project(":dittotrace-schematic-files"))
        }
    }
}
