package dittotrace.expressions

import kotlin.test.Test
import kotlin.test.assertEquals

/** Ported from KiCad's test_text_eval_parser.cpp and test_text_eval_parser_core.cpp. */
class ExpressionTest {
    @Test
    fun basicArithmetic() = check(
        $$"""
            Text @{2 + 3} more text => Text 5 more text
            @{10 - 4} => 6
            @{7 * 8} => 56
            @{15 / 3} => 5
            @{17 % 5} => 2
            @{2^3} => 8
            @{2 + 3 * 4} => 14
            @{(2 + 3) * 4} => 20
            @{2^3^2} => 512
            @{-5} => -5
            @{+5} => 5
            @{3.14 + 1.86} => 5
            @{10.5 / 2} => 5.25
            @{3.5 * 2} => 7
            @{1 / 0} => error
            @{1 % 0} => error
            @{2 + 2} and @{3 * 3} => 4 and 9
            """,
    )

    @Test
    fun variableSubstitution() = check(
        $$"""
            @{${x}} => 10
            @{${y}} => 5
            Hello ${name}! => Hello KiCad!
            @{${x} + ${y}} => 15
            @{${x} * ${y}} => 50
            @{${x} - ${y}} => 5
            @{${x} / ${y}} => 2
            Product: @{${x} * ${y}} units => Product: 50 units
            Version ${version}.0 => Version 8.0
            @{${undefined}} => error
            Welcome to ${name} => Welcome to KiCad
            """,
        "x" to Value.Number(10.0),
        "y" to Value.Number(5.0),
        "name" to Value.Text("KiCad"),
        "version" to Value.Number(8.0),
    )

    @Test
    fun stringOperations() = check(
        $$"""
            @{"Hello" + " " + "World"} => Hello World
            @{${prefix} + " " + ${suffix}} => Hello World
            @{"Count: " + 42} => Count: 42
            @{42 + " items"} => 42 items
            @{"Simple string"} => Simple string
            Prefix @{"middle"} suffix => Prefix middle suffix
            """,
        "prefix" to Value.Text("Hello"),
        "suffix" to Value.Text("World"),
    )

    @Test
    fun mathematicalFunctions() = check(
        $$"""
            @{abs(-5)} ~> 5
            @{abs(3.14)} ~> 3.14
            @{sqrt(16)} ~> 4
            @{sqrt(2)} ~> 1.414
            @{pow(2, 3)} ~> 8
            @{pow(3, 2)} ~> 9
            @{floor(3.7)} ~> 3
            @{ceil(3.2)} ~> 4
            @{round(3.7)} ~> 4
            @{round(3.2)} ~> 3
            @{round(3.14159, 2)} ~> 3.14
            @{min(5, 3, 8, 1)} ~> 1
            @{max(5, 3, 8, 1)} ~> 8
            @{min(3.5, 3.1)} ~> 3.1
            @{sum(1, 2, 3, 4)} ~> 10
            @{avg(2, 4, 6)} ~> 4
            @{sqrt(-1)} => error
            """,
    )

    @Test
    fun stringFunctions() = check(
        $$"""
            @{upper("hello world")} => HELLO WORLD
            @{lower("HELLO WORLD")} => hello world
            @{upper(${text})} => HELLO WORLD
            @{concat("Hello", " ", "World")} => Hello World
            @{concat("Count: ", 42, " items")} => Count: 42 items
            @{beforefirst("hello.world.txt", ".")} => hello
            @{beforelast("hello.world.txt", ".")} => hello.world
            @{afterfirst("hello.world.txt", ".")} => world.txt
            @{afterlast("hello.world.txt", ".")} => txt
            @{beforefirst(${text}, " ")} => Hello
            @{replace("Hello World", "l", "L")} => HeLLo WorLd
            @{replace("Hello World", "llo", "y there")} => Hey there World
            @{replace(${text}, "l", "L")} => HeLLo WorLd
            """,
        "text" to Value.Text("Hello World"),
    )

    @Test
    fun formattingFunctions() = check(
        $$"""
            @{format(3.14159)} => 3.14
            @{format(3.14159, 3)} => 3.142
            @{format(1234.5)} => 1234.50
            @{fixed(3.14159, 2)} => 3.14
            @{currency(1234.56)} => $1234.56
            @{currency(999.99, "€")} => €999.99
            """,
    )

    @Test
    fun conditionalFunctions() = check(
        $$"""
            @{if(1, "true", "false")} => true
            @{if(0, "true", "false")} => false
            @{if(${x} > ${y}, "greater", "not greater")} => greater
            @{if(${x} < ${y}, "less", "not less")} => not less
            @{if(1, 42, 24)} => 42
            @{if(0, 42, 24)} => 24
            """,
        "x" to Value.Number(10.0),
        "y" to Value.Number(5.0),
    )

    @Test
    fun complexExpressions() = check(
        $$"""
            @{2 * ${pi} * ${radius}} ~> 31.42
            @{${pi} * pow(${radius}, 2)} ~> 78.54
            @{sqrt(pow(3, 2) + pow(4, 2))} ~> 5
            @{max(abs(-5), sqrt(16), floor(3.7))} ~> 5
            @{round(avg(1.1, 2.2, 3.3), 1)} ~> 2.2
            Circle with radius @{${radius}} has area @{format(${pi} * pow(${radius}, 2), 1)} => Circle with radius 5 has area 78.5
            """,
        "pi" to Value.Number(3.14159),
        "radius" to Value.Number(5.0),
    )

    @Test
    fun errorHandling() = check(
        $$"""
            @{2 +} => error
            @{(2 + 3 => error
            @{2 + 3)} => error
            @{} => error
            @{unknownfunc(1, 2)} => error
            @{abs()} => error
            @{abs(1, 2)} => error
            @{sqrt()} => error
            @{1 / 0} => error
            @{sqrt(-1)} => error
            Plain text => Plain text
            @{2 + 2} => 4
            """,
    )

    @Test
    fun randomFunctions() {
        var next = 0.25
        val evaluator = Evaluator(object : Surroundings by FixedSurroundings() {
            override fun random() = next.also { next += 0.5 }
        })
        assertEquals("0.25", evaluator.evaluate("@{random()}").text)
        assertEquals("0.75", evaluator.evaluate("@{random()}").text)
    }

    @Test
    fun valueUtils() {
        assertEquals(42.5, Value.Number(42.5).number)
        assertEquals(123.45, Value.Text("123.45").number)
        assertEquals(null, parseWhole("not_a_number"))
        assertEquals("42", Value.Number(42.0).toString())
        assertEquals("Hello", Value.Text("Hello").toString())
        check(
            $$"""
            @{10 + 3} => 13
            @{10 - 3} => 7
            @{10 * 3} => 30
            @{10 / 3} ~> 3.333
            @{10 % 3} => 1
            @{10 ^ 3} => 1000
            @{10 / 0} => error
            @{10 % 0} => error
            @{"Hello " + "World"} => Hello World
            @{42 + " items"} => 42 items
            @{"not_a_number" * 2} => error
            """,
        )
    }

    @Test
    fun functionEvaluation() = check(
        $$"""
            @{abs(-5)} => 5
            @{sqrt(16)} => 4
            @{sqrt(-1)} => error
            @{max(3, 7, 1)} => 7
            @{upper("hello")} => HELLO
            @{format(3.14159, 2)} => 3.14
            @{unknownfunc(1)} => error
            @{today()} => 20000
            @{random()} => 0.25
            """,
    )

    @Test
    fun documentProcessor() = check("Value is @{2.0 + 3.0} units => Value is 5 units")

    @Test
    fun sumOfManyTerms() {
        val terms = (0 until 100).joinToString(" + ")
        assertEquals("4950", Evaluator(FixedSurroundings()).evaluate("@{$terms}").text)
    }

    @Test
    fun manyExpressionsInOneText() {
        val text = (0 until 50).joinToString(" ") { "@{$it * 2}" }
        assertEquals((0 until 50).joinToString(" ") { "${it * 2}" }, Evaluator(FixedSurroundings()).evaluate(text).text)
    }
}
