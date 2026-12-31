package dittotrace.files

import kotlin.io.encoding.Base64

internal fun decodeBase64(digits: ByteArray): ByteArray? = try {
    Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(digits)
} catch (_: IllegalArgumentException) {
    null
}

/** [content] in base 64, in lines of the 76 digits that mail has. */
internal fun base64Lines(content: ByteArray): List<String> = Base64.encode(content).chunked(LINE_LENGTH)

private const val LINE_LENGTH = 76
