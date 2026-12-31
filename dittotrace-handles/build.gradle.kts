// Shapes changed by the points and sides they are taken hold of.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-geometry"))
            implementation(project(":dittotrace-maths"))
        }
    }
}
