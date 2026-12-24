// What boards and schematics draw: text and its fonts, colours, lines and shapes.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-expressions"))
            api(project(":dittotrace-geometry"))
            api(project(":dittotrace-model"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-strokefont"))
            implementation(project(":dittotrace-syntax"))
        }
    }
}
