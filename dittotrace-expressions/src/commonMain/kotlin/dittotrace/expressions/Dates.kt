package dittotrace.expressions

/** Dates as days since the first of January 1970. */
object Dates {
    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
    )
    private val MONTH_DAYS = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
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
        return Date((yearOfEra + era * YEARS_IN_ERA + if (month <= 2) 1 else 0).toInt(), month, day)
    }

    private fun daysOf(year: Int, month: Int, day: Int): Int? {
        if (month !in 1..12 || day !in 1..daysIn(month, year)) return null
        val fromMarch = if (month <= 2) year.toLong() - 1 else year.toLong()
        val yearOfEra = fromMarch.mod(YEARS_IN_ERA)
        val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val dayOfEra = yearOfEra * DAYS_IN_YEAR + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return (fromMarch.floorDiv(YEARS_IN_ERA) * DAYS_IN_400_YEARS + dayOfEra - DAYS_TO_1970).toInt()
    }

    private fun daysIn(month: Int, year: Int): Int {
        val isLeapYear = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        return MONTH_DAYS[month - 1] + if (month == 2 && isLeapYear) 1 else 0
    }

    fun parse(text: String): Int? {
        val ends = listOf("年년", "月월", "日일").map { marks -> marks.firstNotNullOfOrNull { mark -> text.indexOf(mark).takeIf { it >= 0 } } }
        if (null !in ends) return daysOfMarked(text, ends.filterNotNull())
        val separator = "-/.".find { it in text } ?: return daysOfDigits(text)
        val parts = text.split(separator).let { if (it.last().isEmpty()) it.dropLast(1) else it }.map { leadingInt(it) }
        return if (null in parts) null else daysOfParts(parts.filterNotNull(), separator)
    }

    /** The date of [text] where year, month and day each end with a sign of their own. */
    private fun daysOfMarked(text: String, ends: List<Int>): Int? {
        if (ends != ends.sorted()) return null
        val parts = ends.mapIndexed { i, end -> leadingInt(text.substring(if (i == 0) 0 else ends[i - 1] + 1, end)) }
        val (year, month, day) = parts
        return if (year == null || month == null || day == null) null else daysOf(year, month, day)
    }

    /** The date of eight digits. */
    private fun daysOfDigits(text: String): Int? {
        if (text.length != "yyyymmdd".length || !text.all { it in '0'..'9' }) return null
        val year = text.substring(0, text.length - 2 * 2).toInt()
        return daysOf(year, text.dropLast(2).takeLast(2).toInt(), text.takeLast(2).toInt())
    }

    private fun daysOfParts(parts: List<Int>, separator: Char): Int? {
        if (parts.size !in 1..3) return null
        if (parts.size <= 2) return daysOf(parts[0], parts.getOrElse(1) { 1 }, 1)
        val (first, second, third) = parts
        return when {
            separator == '/' && first in 1..12 && second in 1..31 -> daysOf(third, first, second)
            separator == '/' && second in 1..12 -> daysOf(third, second, first)
            else -> daysOf(first, second, third)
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
            "short" -> "${MONTHS[date.month - 1].take(SHORT_NAME)} ${date.day}, ${date.year}"
            "Chinese", "chinese", "CN", "cn", "中文", "Japanese", "japanese", "JP", "jp", "日本語" -> "${date.year}年${month}月${day}日"
            "Korean", "korean", "KR", "kr", "한국어" -> "${date.year}년 ${month}월 ${day}일"
            else -> "$year-$month-$day"
        }
    }

    fun weekday(days: Int): String = WEEKDAYS[(days.toLong() + WEEKDAYS.indexOf("Thursday")).mod(WEEKDAYS.size)]

    /** The time of day of [seconds] since the start of 1970, where the clock is. */
    fun formatTime(seconds: Long, format: String): String {
        val inDay = seconds.mod(SECONDS_IN_DAY).toInt()
        val hour = inDay / 3600
        val minutes = twoDigits(inDay / 60 % 60)
        val rest = twoDigits(inDay % 60)
        return when (format) {
            "12h" -> "${if (hour % HALF_DAY == 0) HALF_DAY else hour % HALF_DAY}:$minutes:$rest ${if (hour >= HALF_DAY) "PM" else "AM"}"
            "HH_MM_SS", "filename" -> "${twoDigits(hour)}h${minutes}m${rest}s"
            "short" -> "${twoDigits(hour)}:$minutes"
            else -> "${twoDigits(hour)}:$minutes:$rest"
        }
    }

    private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

    const val SECONDS_IN_DAY: Long = 86_400
    private const val HALF_DAY = 12
    private const val SHORT_NAME = 3
    private const val YEARS_IN_ERA = 400L
    private const val DAYS_IN_YEAR = 365L
    private const val DAYS_IN_400_YEARS = 146_097L
    private const val DAYS_TO_1970 = 719_468L
}
