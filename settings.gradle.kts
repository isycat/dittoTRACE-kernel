rootProject.name = "dittoTRACE-kernel"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include(":dittotrace-testkit", ":dittotrace-packing", ":dittotrace-barcode", ":dittotrace-bench", ":dittotrace-maths", ":dittotrace-geometry", ":dittotrace-syntax", ":dittotrace-yaml", ":dittotrace-model", ":dittotrace-strokefont", ":dittotrace-drawing", ":dittotrace-outlinefont", ":dittotrace-drawing-files", ":dittotrace-drawing-format", ":dittotrace-settings-format", ":dittotrace-nets", ":dittotrace-expressions", ":dittotrace-schematic", ":dittotrace-schematic-connectivity", ":dittotrace-schematic-checks", ":dittotrace-schematic-view", ":dittotrace-schematic-pdf", ":dittotrace-export", ":dittotrace-step", ":dittotrace-schematic-editing", ":dittotrace-board", ":dittotrace-board-files", ":dittotrace-board-format", ":dittotrace-board-connectivity", ":dittotrace-board-view", ":dittotrace-board-rules", ":dittotrace-board-project", ":dittotrace-work", ":dittotrace-solver", ":dittotrace-snapping", ":dittotrace-board-snapping", ":dittotrace-schematic-snapping", ":dittotrace-board-zones", ":dittotrace-board-lengths", ":dittotrace-board-channels", ":dittotrace-board-placement", ":dittotrace-board-fabrication", ":dittotrace-board-checks", ":dittotrace-board-fixes", ":dittotrace-board-tables", ":dittotrace-board-constraints", ":dittotrace-board-editing", ":dittotrace-board-handles", ":dittotrace-handles", ":dittotrace-board-sync", ":dittotrace-routing", ":dittotrace-autorouting", ":dittotrace-board-generators", ":dittotrace-netlist", ":dittotrace-files", ":dittotrace-gerber", ":dittotrace-pdf", ":dittotrace-schematic-files", ":dittotrace-schematic-format", ":dittotrace-project", ":dittotrace-netlist-files", ":dittotrace-parts-list", ":dittotrace-library-search", ":dittotrace-parts-catalogue", ":dittotrace-easyeda", ":dittotrace-footprints", ":dittotrace-footprint-checks", ":dittotrace-footprint-libraries", ":dittotrace-simulation", ":dittotrace-schematic-simulation")
