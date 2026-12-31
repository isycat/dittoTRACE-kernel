// Gerber files as they are written: apertures, strokes, regions, and what the X2 attributes say about them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-geometry"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-syntax"))
        }
    }
}
