// What a point or a box that is moved can snap to, and the best place that meets several of these at once.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-geometry"))
            api(project(":dittotrace-model"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-packing"))
        }
    }
}
