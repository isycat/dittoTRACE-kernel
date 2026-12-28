// Text drawn with the TrueType and OpenType fonts of the program that uses the kernel.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            api(project(":dittotrace-model"))
            implementation(project(":dittotrace-files"))
            implementation(project(":dittotrace-geometry"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-testkit"))
        }
    }
}
