package dittotrace.expressions

/** Dates as days since the first of January 1970. */
internal object Dates {
    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
    )
    private val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    private class Date(val year: Int, val month: Int, val day: Int)

    /** The years are counted from March, so that the leap day is the last of its year. */
    private fun dateOf(days: Int): Date {
        val fromMarch = days.toLong() + DAYS_TO_1970
        val era = fromMarch.floorDiv(DAYS_IN_400_YEARS)
        val dayOfEra = fromMarch.mod(DAYS_IN_400_YEARS)
        val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36_524 - dayOfEra / 146_096) / DAYS_IN_YEAR
        val dayOfYear = dayOfEra - (DAYS_IN_YEAR * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        val monthFromMarch = (5 * dayOfYear + 2) / 153
        val day = (dayOfYear - (153 * monthFromMarch + 2) / 5 + 1).toInt()
        val month = (if (monthFromMarch < 10) monthFromMarch + 3 else monthFromMarch - 9).toInt()
        return Date((yearOfEra + era * 400 + if (month <= 2) 1 else 0).toInt(), month, day)
    }

    private fun daysOf(year: Int, month: Int, day: Int): Int? {
        if (month !in 1..12 || day !in 1..daysIn(month, year)) return null
        val fromMarch = if (month <= 2) year.toLong() - 1 else year.toLong()
        val yearOfEra = fromMarch.mod(400L)
        val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val dayOfEra = yearOfEra * DAYS_IN_YEAR + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return (fromMarch.floorDiv(400L) * DAYS_IN_400_YEARS + dayOfEra - DAYS_TO_1970).toInt()
    }

    private fun daysIn(month: Int, year: Int): Int = when (month) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    fun parse(text: String): Int? {
        val marks = listOf("年년", "月월", "日일").map { marks -> marks.firstNotNullOfOrNull { mark -> text.indexOf(mark).takeIf { it >= 0 } } }
        val (yearEnd, monthEnd, dayEnd) = marks
        if (yearEnd != null && monthEnd != null && dayEnd != null) {
            if (yearEnd >= monthEnd || monthEnd >= dayEnd) return null
            val year = leadingInt(text.substring(0, yearEnd)) ?: return null
            val month = leadingInt(text.substring(yearEnd + 1, monthEnd)) ?: return null
            return daysOf(year, month, leadingInt(text.substring(monthEnd + 1, dayEnd)) ?: return null)
        }
        val separator = "-/.".find { it in text }
        if (separator == null) {
            if (text.length != 8 || !text.all { it in '0'..'9' }) return null
            val number = text.toInt()
            return daysOf(number / 10_000, number / 100 % 100, number % 100)
        }
        val parts = text.split(separator).let { if (it.last().isEmpty()) it.dropLast(1) else it }.map { leadingInt(it) ?: return null }
        return when {
            parts.isEmpty() || parts.size > 3 -> null
            parts.size < 3 -> daysOf(parts[0], parts.getOrElse(1) { 1 }, 1)
            separator == '/' && parts[0] <= 12 && parts[1] <= 31 -> daysOf(parts[2], parts[0], parts[1])
            separator == '/' && parts[1] <= 12 -> daysOf(parts[2], parts[1], parts[0])
            else -> daysOf(parts[0], parts[1], parts[2])
        }
    }

    /** The number [text] begins with, after spaces. */
    private fun leadingInt(text: String): Int? {
        val start = text.trimStart()
        val signs = if (start.startsWith('-') || start.startsWith('+')) 1 else 0
        return (start.take(signs) + start.drop(signs).takeWhile { it in '0'..'9' }).toIntOrNull()
    }

    fun format(days: Int, format: String): String {
        val date = dateOf(days)
        val year = date.year.toString().padStart(4, '0')
        val month = twoDigits(date.month)
        val day = twoDigits(date.day)
        return when (format) {
            "US", "us" -> "$month/$day/$year"
            "EU", "european" -> "$day/$month/$year"
            "long" -> "${MONTHS[date.month - 1]} ${date.day}, ${date.year}"
            "short" -> "${MONTHS[date.month - 1].take(3)} ${date.day}, ${date.year}"
            "Chinese", "chinese", "CN", "cn", "中文", "Japanese", "japanese", "JP", "jp", "日本語" -> "${date.year}年${month}月${day}日"
            "Korean", "korean", "KR", "kr", "한국어" -> "${date.year}년 ${month}월 ${day}일"
            else -> "$year-$month-$day"
        }
    }

    fun weekday(days: Int): String = WEEKDAYS[(days.toLong() + 3).mod(7)]

    /** The time of day of [seconds] since the start of 1970, where the clock is. */
    fun formatTime(seconds: Long, format: String): String {
        val inDay = seconds.mod(SECONDS_IN_DAY).toInt()
        val hour = inDay / 3600
        val minutes = twoDigits(inDay / 60 % 60)
        val rest = twoDigits(inDay % 60)
        return when (format) {
            "12h" -> "${if (hour % 12 == 0) 12 else hour % 12}:$minutes:$rest ${if (hour >= 12) "PM" else "AM"}"
            "HH_MM_SS", "filename" -> "${twoDigits(hour)}h${minutes}m${rest}s"
            "short" -> "${twoDigits(hour)}:$minutes"
            else -> "${twoDigits(hour)}:$minutes:$rest"
        }
    }

    private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

    const val SECONDS_IN_DAY: Long = 86_400
    private const val DAYS_IN_YEAR = 365L
    private const val DAYS_IN_400_YEARS = 146_097L
    private const val DAYS_TO_1970 = 719_468L
}
