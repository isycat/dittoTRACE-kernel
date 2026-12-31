// Groups of vias and tracks that are made from a few values: via stacks, via stitching and tuning patterns.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-board-lengths"))
            api(project(":dittotrace-board-view"))
            api(project(":dittotrace-routing"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
            implementation(project(":dittotrace-board-zones"))
        }
    }
}
