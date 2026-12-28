// Symbols, footprints and 3D models that EasyEDA has for a part, one part at a time as somebody picks it.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board"))
            api(project(":dittotrace-parts-catalogue"))
            api(project(":dittotrace-schematic"))
            api(project(":dittotrace-step"))
            implementation(project(":dittotrace-drawing-files"))
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-footprints"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-schematic-files"))
        }
    }
}
