// The shapes a design is made of and the questions asked of them: collisions, distances, unions, hulls and triangles.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-maths"))
        }
    }
}
