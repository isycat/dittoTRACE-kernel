// STEP files: solids with holes raised from outlines, parts from other STEP files, and assemblies of both.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-geometry"))
            implementation(project(":dittotrace-syntax"))
        }
    }
}
