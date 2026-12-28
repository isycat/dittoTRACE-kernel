// Schematics in dittoTRACE's own format: the files of their sheets, and the symbol files that these name.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing-format"))
            api(project(":dittotrace-schematic"))
            implementation(project(":dittotrace-schematic-files"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-testkit")) }
    }
}
