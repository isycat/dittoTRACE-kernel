// Edits of a schematic that are more than changing an item: numbering its symbols, and what follows from placing and pasting.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-handles"))
            api(project(":dittotrace-schematic-view"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-schematic-connectivity"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-checks"))
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
