package dittotrace.syntax

/** What a token is. A word that is one of the file's keywords is a [WORD] whose [SyntaxReader.keyword] says which. */
enum class Token { OPEN, CLOSE, BAR, WORD, NUMBER, STRING, END }

/** A file that breaks its syntax, and the [line] and [column] of the token where it does, both counted from one. */
class SyntaxError(val reason: String, val line: Int, val column: Int) : Exception("$reason at line $line, column $column")

/**
 * The tokens of a file in KiCad's bracketed syntax, read once from [bytes]. A token stays where it is in the file: no
 * text is made of it unless asked for. A line whose first mark is `#` is a comment.
 */
class SyntaxReader(private val bytes: ByteArray, private val keywords: Keywords, var hasBars: Boolean = true) {
    private val scanner = NumberScanner()

    var token: Token = Token.END
        private set

    /** The keyword a [Token.WORD] spells, [Keywords.NONE] for any other token. */
    var keyword: Int = Keywords.NONE
        private set

    /** The token's bytes, for a string those between its quotes. */
    var start: Int = 0
        private set
    var end: Int = 0
        private set

    /** How many lists the reader is in: one that has just been opened counts, one just closed does not. */
    var depth: Int = 0
        private set

    private var next = 0
    private var hasEscapes = false
    private var isLineStart = true

    fun next(): Token {
        skipBlanks()
        keyword = Keywords.NONE
        start = next
        end = next
        if (next >= bytes.size) return Token.END.also { token = it }
        val c = bytes[next].toInt()
        token = when {
            c == '('.code -> mark(Token.OPEN).also { depth++ }
            c == ')'.code -> mark(Token.CLOSE).also { depth-- }
            c == '|'.code && hasBars -> mark(Token.BAR)
            c == '"'.code -> readString()
            else -> readWord()
        }
        return token
    }

    private fun mark(kind: Token): Token {
        end = ++next
        return kind
    }

    private fun skipBlanks() {
        while (next < bytes.size) {
            val c = bytes[next].toInt()
            when {
                c == '\n'.code -> isLineStart = true
                c == '#'.code && isLineStart -> while (next + 1 < bytes.size && bytes[next + 1].toInt() != '\n'.code) next++
                c != ' '.code && !isBlank(c) -> {
                    isLineStart = false
                    return
                }
            }
            next++
        }
    }

    private fun readString(): Token {
        start = next + 1
        hasEscapes = false
        var i = start
        while (true) {
            val c = if (i < bytes.size) bytes[i].toInt() else '\n'.code
            when (c) {
                '"'.code -> {
                    end = i
                    next = i + 1
                    return Token.STRING
                }
                '\\'.code -> {
                    hasEscapes = true
                    i++
                }
                '\n'.code -> fail("a string with no closing quote")
            }
            i++
        }
    }

    private fun readWord(): Token {
        while (next < bytes.size && !isSeparator(bytes[next].toInt())) next++
        end = next
        val first = bytes[start].toInt()
        val mayBeNumber = first in ZERO..NINE || first == MINUS || first == DOT || first == PLUS
        if (mayBeNumber && scanner.scan(bytes, start, end) && scanner.end == end) return Token.NUMBER
        keyword = keywords.find(bytes, start, end)
        return Token.WORD
    }

    private fun isBlank(c: Int) = c == ' '.code || c == '\t'.code || c == '\n'.code || c == '\r'.code || c == 0

    private fun isSeparator(c: Int) = isBlank(c) || c == '('.code || c == ')'.code || (hasBars && c == '|'.code)

    /** The token's text, a string's with its escapes undone. */
    fun text(): String {
        if (token != Token.STRING || !hasEscapes) return bytes.decodeToString(start, end)
        val plain = ByteSink(end - start)
        var i = start
        while (i < end) {
            val c = bytes[i++].toInt()
            if (c == '\\'.code && i < end) i = undoEscape(i, plain) else plain.byte(c)
        }
        return plain.toString()
    }

    /** The token's text as it is in the file, a string's with its escapes. */
    fun rawText(): String = bytes.decodeToString(start, end)

    /** Appends the token's bytes to [sink] as they are in the file. */
    fun copyTo(sink: ByteSink) = sink.bytes(bytes, start, end)

    /** Appends to [plain] what the escape at [at], just past its backslash, stands for, and gives the place after it. */
    private fun undoEscape(at: Int, plain: ByteSink): Int {
        val c = bytes[at].toInt()
        val simple = ESCAPES.indexOf(c.toChar())
        if (simple >= 0) {
            plain.byte(ESCAPED[simple].code)
            return at + 1
        }
        val isHex = c == 'x'.code
        val base = if (isHex) HEX_BASE else OCTAL_BASE
        val first = if (isHex) at + 1 else at
        val limit = minOf(end, first + if (isHex) HEX_LENGTH else OCTAL_LENGTH)
        var i = first
        var value = 0
        while (i < limit) {
            val digit = bytes[i].toInt().toChar().digitToIntOrNull(base) ?: break
            value = value * base + digit
            i++
        }
        plain.byte(if (i == first) c else value)
        return maxOf(i, at + 1)
    }

    /** The number the token starts with. */
    fun double(): Double {
        if (!scanner.scan(bytes, start, end)) fail("a number is needed here")
        return scanner.toDouble()
    }

    /** The token's number times 10^[places] as a whole number within ±[limit]. */
    fun units(places: Int, limit: Int = Int.MAX_VALUE): Int {
        if (!scanner.scan(bytes, start, end)) fail("a number is needed here")
        return scanner.toUnits(places, limit)
    }

    /** The whole number the token starts with, 0 where it starts with none, as C reads it. */
    fun int(): Int = long().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    fun long(): Long {
        val negative = start < end && bytes[start].toInt() == MINUS
        var i = if (negative || (start < end && bytes[start].toInt() == PLUS)) start + 1 else start
        var value = 0L
        while (i < end && bytes[i].toInt() in ZERO..NINE) value = value * TEN + (bytes[i++].toInt() - ZERO)
        return if (negative) -value else value
    }

    /** Moves past the end of the list the reader is inside, whatever it holds. */
    fun skipList() {
        var depth = 1
        while (depth > 0) {
            when (next()) {
                Token.OPEN -> depth++
                Token.CLOSE -> depth--
                Token.END -> fail("a list with no closing bracket")
                else -> Unit
            }
        }
    }

    /** Stops the reading at the current token. */
    fun fail(reason: String): Nothing {
        var line = 1
        var lineStart = 0
        for (i in 0 until minOf(start, bytes.size)) {
            if (bytes[i].toInt() == '\n'.code) {
                line++
                lineStart = i + 1
            }
        }
        throw SyntaxError(reason, line, start - lineStart + 1)
    }

    private companion object {
        const val ESCAPES = "\"\\abfnrtv"
        const val ESCAPED = "\"\\\u0007\u0008\u000c\n\r\t\u000b"
        const val HEX_BASE = 16
        const val HEX_LENGTH = 2
        const val OCTAL_BASE = 8
        const val OCTAL_LENGTH = 3
    }
}
