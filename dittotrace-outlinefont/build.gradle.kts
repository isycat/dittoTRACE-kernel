// Text drawn with the TrueType and OpenType fonts of the program that uses the kernel.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":dittotrace-drawing"))
            implementation(project(":dittotrace-geometry"))
        }
        commonTest.dependencies {
            implementation(project(":dittotrace-testkit"))
        }
    }
}
