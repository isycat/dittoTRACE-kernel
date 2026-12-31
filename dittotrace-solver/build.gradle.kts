// Finds numbers that hold to relations, as the points of shapes that are drawn to touch, to be parallel or to have a length.
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":dittotrace-maths"))
        }
    }
}
