package dittotrace.files

import dittotrace.model.Uuid

/** An id for what has none in the file. */
fun KicadReader.newId(): Uuid = Uuid.random(random)

/** Reads an id that is the rest of a list. One the file used before is taken as the next that is free. */
fun KicadReader.onlyId(): Uuid {
    var id = Uuid.parse(text()) ?: newId()
    while (!used.add(id)) id = id.next()
    close()
    return id
}

/** Reads an id that others can have too. */
fun KicadReader.anyId(): Uuid = anyText().let { Uuid.parse(it) ?: newId() }
