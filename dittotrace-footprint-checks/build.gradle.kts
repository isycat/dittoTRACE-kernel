// The faults of a footprint on its own, before it is on any board, and what would mend them.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-footprints"))
            api(project(":dittotrace-board-checks"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-testkit"))
        }
    }
}
