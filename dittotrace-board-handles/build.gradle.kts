// Items of a board changed by the points and sides they are taken hold of, one at a time or many as a block.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-view"))
            api(project(":dittotrace-board-constraints"))
            api(project(":dittotrace-handles"))
            api(project(":dittotrace-routing"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
        }
    }
}
