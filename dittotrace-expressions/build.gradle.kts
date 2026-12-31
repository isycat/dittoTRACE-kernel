// What a text says once its ${variables} are filled in and its @{expressions} worked out.
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":dittotrace-syntax"))
        }
    }
}
