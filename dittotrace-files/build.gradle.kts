// What KiCad's files have in common: the words they are written in, and texts, lines, paper and embedded files.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-model"))
            api(project(":dittotrace-nets"))
            api(project(":dittotrace-syntax"))
            api(project(":dittotrace-packing"))
            implementation(project(":dittotrace-maths"))
        }
    }
}
