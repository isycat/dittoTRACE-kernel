package dittotrace.step

/** A colour with parts from 0 to 1; an [alpha] of 1 lets no light through. */
data class Paint(val red: Double, val green: Double, val blue: Double, val alpha: Double = 1.0)

/** A body with its name and colour. */
class PaintedSlab(val slab: Slab, val name: String, val paint: Paint)

/** What the head of a STEP file says of it. */
class StepHead(val fileName: String, val time: String, val program: String, val description: String = "")

/** A STEP file with one assembly called [name], made of parts that each can be there more than once. */
class StepAssembly(private val name: String) {
    private val writer = StepWriter()
    private val slabs = SlabWriter(writer)
    private val products = ProductWriter(writer)
    private val paints = PaintWriter(writer)
    private val instances = ArrayList<Instance>()

    /** A part that can be put into the assembly. */
    class Part internal constructor(internal val product: Product)

    /** A part made of [bodies]. */
    fun part(name: String, bodies: List<PaintedSlab>): Part {
        val solids = bodies.map { slabs.write(it.slab, it.name) }
        val kind = if (bodies.any { it.slab.isSheet }) "MANIFOLD_SURFACE_SHAPE_REPRESENTATION" else "ADVANCED_BREP_SHAPE_REPRESENTATION"
        val space = products.space
        paints.write(solids.zip(bodies) { solid, body -> solid to body.paint }, space)
        return Part(products.product(name, writer.add("$kind('',${list(listOf(products.origin) + solids)},#$space)")))
    }

    /** The part in [file], [scale] times its size. Throws a [StepError] where no part is found in it. */
    fun part(name: String, file: StepFile, scale: Double = 1.0): Part {
        val roots = PartRoot.of(file)
        val scaled = if (scale == 1.0) file else file.scaled(scale)
        val start = scaled.lastId + 1
        val texts = HashMap<Int, String>()
        texts[start] = "AXIS2_PLACEMENT_3D('',#${start + 1},$,$)"
        texts[start + 1] = "CARTESIAN_POINT('',(0.,0.,0.))"
        for (root in roots) texts[root.shape] = file.shapeWith(root.shape, start)
        roots.singleOrNull()?.let { file.productOf(it.definition) }?.let { texts[it] = file.renamed(it, name) }
        val number = writer.add(scaled.with(texts))
        val found = roots.map { Product(number(it.definition), number(it.shape), number(start)) }
        return Part(found.singleOrNull() ?: products.assembly(name, found.map { Instance(it, name, Pose()) }))
    }

    /** Puts [part] into the assembly as [pose] says, where it goes by [name]. */
    fun place(part: Part, name: String, pose: Pose = Pose()) {
        instances += Instance(part.product, name, pose)
    }

    /** The file. Nothing can be added after it was asked for. */
    fun file(head: StepHead): ByteArray {
        products.assembly(name, instances)
        val out = ByteText()
        out.add("ISO-10303-21;\nHEADER;\nFILE_DESCRIPTION((${quoted(head.description)}),'2;1');\n")
        out.add("FILE_NAME(${quoted(head.fileName)},${quoted(head.time)},(''),(''),${quoted(head.program)},${quoted(head.program)},'');\n")
        out.add("FILE_SCHEMA(('AUTOMOTIVE_DESIGN { 1 0 10303 214 1 1 1 1 }'));\nENDSEC;\nDATA;\n")
        out.add(writer.out)
        out.add("ENDSEC;\nEND-ISO-10303-21;\n")
        return out.bytes()
    }
}
