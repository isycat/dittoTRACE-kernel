// What is wired to what in a schematic: its nets and buses, and their names.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies { implementation(project(":dittotrace-schematic-files")) }
    }
}
