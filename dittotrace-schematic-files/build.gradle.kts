// KiCad's schematic and symbol library files, read and written.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic"))
            api(project(":dittotrace-schematic-checks"))
            api(project(":dittotrace-files"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-schematic-editing"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-testkit")) }
    }
}
