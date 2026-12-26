// PDF files as they are written: pages of lines, areas, texts that can be searched, pictures, links and bookmarks.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            implementation(project(":dittotrace-maths"))
            implementation(project(":dittotrace-packing"))
            implementation(project(":dittotrace-syntax"))
        }
    }
}
