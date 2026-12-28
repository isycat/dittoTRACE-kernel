// A schematic as a PDF file, to read, to send and to print.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-schematic"))
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-outlinefont"))
            implementation(project(":dittotrace-pdf"))
            implementation(project(":dittotrace-schematic-view"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-schematic-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
