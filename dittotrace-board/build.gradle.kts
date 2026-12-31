// The board: its layers, nets and items, and the footprints with their pads.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-barcode"))
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-geometry"))
            api(project(":dittotrace-model"))
            api(project(":dittotrace-nets"))
            implementation(project(":dittotrace-maths"))
        }
    }
}
