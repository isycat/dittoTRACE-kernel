package dittotrace.step

/** A product of a file, by the numbers of its definition, of its shape and of the start of the space that this is in. */
internal class Product(val definition: Int, val shape: Int, val origin: Int)

/** A product that is part of another, where it goes by [name]. */
internal class Instance(val product: Product, val name: String, val pose: Pose)

/** Writes products and how they are put together. */
internal class ProductWriter(private val writer: StepWriter) {
    private val context = writer.add("APPLICATION_CONTEXT('core data for automotive mechanical design processes')")
    private val mechanical = writer.add("PRODUCT_CONTEXT('',#$context,'mechanical')")
    private val design = writer.add("PRODUCT_DEFINITION_CONTEXT('part definition',#$context,'design')")
    private var usages = 0

    /** The space that shapes are in, with its units: millimetres and radians. */
    val space: Int

    /** The start of the space. */
    val origin: Int = writer.placement(Place(0.0, 0.0, 0.0), UP, RIGHT)

    init {
        writer.add("APPLICATION_PROTOCOL_DEFINITION('international standard','automotive_design',2000,#$context)")
        val length = writer.add("(LENGTH_UNIT()NAMED_UNIT(*)SI_UNIT(.MILLI.,.METRE.))")
        val angle = writer.add("(NAMED_UNIT(*)PLANE_ANGLE_UNIT()SI_UNIT($,.RADIAN.))")
        val solidAngle = writer.add("(NAMED_UNIT(*)SI_UNIT($,.STERADIAN.)SOLID_ANGLE_UNIT())")
        val accuracy = "UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.E-07),#$length,'distance_accuracy_value','confusion accuracy')"
        val known = writer.add(accuracy)
        space = writer.add(
            "(GEOMETRIC_REPRESENTATION_CONTEXT(3)GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#$known))" +
                "GLOBAL_UNIT_ASSIGNED_CONTEXT(${list(listOf(length, angle, solidAngle))})REPRESENTATION_CONTEXT('','3D'))",
        )
    }

    /** A product called [name] with this [shape]. */
    fun product(name: String, shape: Int): Product {
        val text = quoted(name)
        val product = writer.add("PRODUCT($text,$text,'',(#$mechanical))")
        writer.add("PRODUCT_RELATED_PRODUCT_CATEGORY('part',$,(#$product))")
        val formation = writer.add("PRODUCT_DEFINITION_FORMATION('','',#$product)")
        val definition = writer.add("PRODUCT_DEFINITION('design','',#$formation,#$design)")
        val described = writer.add("PRODUCT_DEFINITION_SHAPE('','',#$definition)")
        writer.add("SHAPE_DEFINITION_REPRESENTATION(#$described,#$shape)")
        return Product(definition, shape, origin)
    }

    /** A product called [name] that is made of [parts]. */
    fun assembly(name: String, parts: List<Instance>): Product {
        val places = parts.map { writer.placement(it.pose.at, it.pose.z, it.pose.x) }
        val whole = product(name, writer.add("SHAPE_REPRESENTATION('',${list(listOf(origin) + places)},#$space)"))
        for ((part, place) in parts.zip(places)) {
            val child = part.product
            val text = quoted(part.name)
            val usage = writer.add("NEXT_ASSEMBLY_USAGE_OCCURRENCE('${++usages}',$text,'',#${whole.definition},#${child.definition},$)")
            val move = writer.add("ITEM_DEFINED_TRANSFORMATION('','',#${child.origin},#$place)")
            val relation = writer.add(
                "(REPRESENTATION_RELATIONSHIP('','',#${child.shape},#${whole.shape})" +
                    "REPRESENTATION_RELATIONSHIP_WITH_TRANSFORMATION(#$move)SHAPE_REPRESENTATION_RELATIONSHIP())",
            )
            val placed = writer.add("PRODUCT_DEFINITION_SHAPE('Placement','Placement of an item',#$usage)")
            writer.add("CONTEXT_DEPENDENT_SHAPE_REPRESENTATION(#$relation,#$placed)")
        }
        return whole
    }
}
