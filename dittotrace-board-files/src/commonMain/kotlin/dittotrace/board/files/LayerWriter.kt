package dittotrace.board.files

import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.containsAll
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

internal fun SyntaxWriter.layer(layer: Layer, isKnockout: Boolean = false): Unit = list("layer") {
    string(layer.fileName)
    if (isKnockout) word("knockout")
}

/** Writes [layers], those that come in pairs or sets under one name unless each [isNamed]. */
internal fun SyntaxWriter.layers(layers: LayerSet, frame: WriteFrame, isNamed: Boolean = false): Unit = list("layers") {
    var left = layers
    if (!isNamed) {
        if (layers.containsAll(frame.copper)) {
            string("*.Cu")
            left -= LayerSet.ALL_COPPER
        } else if (layers and frame.copper == LayerSet.OUTER_COPPER) {
            // KiCad reads this, but writes the name of all layers here itself.
            string("F&B.Cu")
            left -= LayerSet.OUTER_COPPER
        }
        for ((name, pair) in PAIRS) {
            if (!left.containsAll(pair)) continue
            string(name)
            left -= pair
        }
    }
    left.forEach { string(it.fileName) }
}
