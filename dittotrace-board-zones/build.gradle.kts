// The copper of zones: what is left of their outlines when all that they keep off is cut out.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-board-rules"))
            api(project(":dittotrace-board-connectivity"))
            api(project(":dittotrace-work"))
            implementation(project(":dittotrace-maths"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-board-files"))
            implementation(project(":dittotrace-board-project"))
        }
    }
}
