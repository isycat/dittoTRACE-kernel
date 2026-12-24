package dittotrace.expressions

import kotlin.test.Test

/** Ported from KiCad's test_text_eval_parser_datetime.cpp. */
class DateExpressionTest {
    @Test
    fun dateFormatting() = check(
        $$"""
            @{dateformat(0)} => 1970-01-01
            @{dateformat(0, "ISO")} => 1970-01-01
            @{dateformat(0, "iso")} => 1970-01-01
            @{dateformat(0, "US")} => 01/01/1970
            @{dateformat(0, "us")} => 01/01/1970
            @{dateformat(0, "EU")} => 01/01/1970
            @{dateformat(0, "european")} => 01/01/1970
            @{dateformat(0, "long")} => January 1, 1970
            @{dateformat(0, "short")} => Jan 1, 1970
            @{dateformat(365)} => 1971-01-01
            @{dateformat(1000)} => 1972-09-27
            @{weekdayname(0)} => Thursday
            @{weekdayname(1)} => Friday
            @{weekdayname(2)} => Saturday
            @{weekdayname(3)} => Sunday
            @{weekdayname(4)} => Monday
            @{weekdayname(5)} => Tuesday
            @{weekdayname(6)} => Wednesday
            @{weekdayname(7)} => Thursday
            @{dateformat(-1)} => 1969-12-31
            @{weekdayname(-1)} => Wednesday
            """,
    )

    @Test
    fun cJKDateFormatting() = check(
        $$"""
            @{dateformat(0, "Chinese")} => 1970年01月01日
            @{dateformat(0, "chinese")} => 1970年01月01日
            @{dateformat(0, "CN")} => 1970年01月01日
            @{dateformat(0, "cn")} => 1970年01月01日
            @{dateformat(0, "Japanese")} => 1970年01月01日
            @{dateformat(0, "japanese")} => 1970年01月01日
            @{dateformat(0, "JP")} => 1970年01月01日
            @{dateformat(0, "jp")} => 1970年01月01日
            @{dateformat(0, "Korean")} => 1970년 01월 01일
            @{dateformat(0, "korean")} => 1970년 01월 01일
            @{dateformat(0, "KR")} => 1970년 01월 01일
            @{dateformat(0, "kr")} => 1970년 01월 01일
            @{dateformat(365, "Chinese")} => 1971年01月01日
            @{dateformat(365, "Japanese")} => 1971年01月01日
            @{dateformat(365, "Korean")} => 1971년 01월 01일
            @{dateformat(1000, "Chinese")} => 1972年09月27日
            @{dateformat(1000, "Japanese")} => 1972年09月27日
            @{dateformat(1000, "Korean")} => 1972년 09월 27일
            @{dateformat(-1, "Chinese")} => 1969年12月31日
            @{dateformat(-1, "Japanese")} => 1969年12月31日
            @{dateformat(-1, "Korean")} => 1969년 12월 31일
            @{dateformat(789, "Chinese")} => 1972年02月29日
            @{dateformat(789, "Japanese")} => 1972年02月29日
            @{dateformat(789, "Korean")} => 1972년 02월 29일
            """,
    )

    @Test
    fun cJKDateParsing() = check(
        $$"""
            @{dateformat(0)} => 1970-01-01
            @{upper("test")} => TEST
            @{datestring("2024-03-15")} => 19797
            @{datestring("1970-01-01")} => 0
            @{datestring('2024年03月15日')} => 19797
            @{datestring('1970年01月01日')} => 0
            @{datestring('2024年01月01日')} => 19723
            @{datestring('1972年02月29日')} => 789
            @{datestring('1969年12月31日')} => -1
            @{datestring("2024년 03월 15일")} => 19797
            @{datestring("1970년 01월 01일")} => 0
            @{datestring("2024년 01월 01일")} => 19723
            @{datestring("1972년 02월 29일")} => 789
            @{datestring("1969년 12월 31일")} => -1
            @{datestring("2024년03월15일")} => 19797
            @{datestring("1970년01월01일")} => 0
            @{dateformat(datestring('2024年03월15일'), 'ISO')} => 2024-03-15
            @{dateformat(datestring('2024년 03월 15일'), 'ISO')} => 2024-03-15
            @{dateformat(datestring('1970年01月01日'), 'US')} => 01/01/1970
            @{dateformat(datestring('1970년 01월 01일'), 'EU')} => 01/01/1970
            @{dateformat(datestring('2024年03월15日'), 'Chinese')} => 2024年03月15日
            @{dateformat(datestring('2024년 03월 15일'), 'Korean')} => 2024년 03월 15일
            @{datestring('2024年13月15日')} => error
            @{datestring('2024년 02월 30일')} => error
            @{datestring('2024年02月')} => error
            @{datestring('2024년')} => error
            """,
    )

    @Test
    fun compactDateParsing() = check(
        $$"""
            @{dateformat(datestring("19700101"))} => 1970-01-01
            @{dateformat(datestring("20240229"))} => 2024-02-29
            @{dateformat(datestring("20241231"))} => 2024-12-31
            @{datestring("20240230")} => error
            @{datestring("20230229")} => error
            @{datestring("20241301")} => error
            @{datestring("20249901")} => error
            @{datestring("20240001")} => error
            @{datestring("20240100")} => error
            @{datestring("2024abcd")} => error
            """,
    )

    @Test
    fun dateArithmetic() = check(
        $$"""
            @{dateformat(0 + 1)} => 1970-01-02
            @{dateformat(0 + 7)} => 1970-01-08
            @{dateformat(0 + 30)} => 1970-01-31
            @{dateformat(0 + 365)} => 1971-01-01
            @{dateformat(365 + 365 + 366)} => 1973-01-01
            @{365 - 0} => 365
            @{weekdayname(today())} => Friday
            """,
    )

    @Test
    fun dateEdgeCases() = check(
        $$"""
            @{dateformat(365 + 365 + 59)} => 1972-02-29
            @{dateformat(365 + 365 + 60)} => 1972-03-01
            @{dateformat(365 - 1)} => 1970-12-31
            @{dateformat(365)} => 1971-01-01
            @{dateformat(30)} => 1970-01-31
            @{dateformat(31)} => 1970-02-01
            @{dateformat(58)} => 1970-02-28
            @{dateformat(59)} => 1970-03-01
            @{dateformat(36525)} => 2070-01-01
            @{dateformat(-365)} => 1969-01-01
            @{dateformat(-1)} => 1969-12-31
            @{weekdayname(-1)} => Wednesday
            @{weekdayname(-7)} => Thursday
            @{weekdayname(7000)} => Thursday
            """,
    )

    @Test
    fun currentDateTime() = check(
        $$"""
            @{today()} => 20000
            @{now()} => 1728000000
            @{dateformat(today(), "ISO")} => 2024-10-04
            """,
    )

    @Test
    fun dateTimeFunctions() = check(
        $$"""
            @{dateformat(0)} => 1970-01-01
            @{dateformat(0, "ISO")} => 1970-01-01
            @{dateformat(0, "US")} => 01/01/1970
            @{weekdayname(0)} => Thursday
            """,
    )

    @Test
    fun dateFormattingMixed() = check(
        $$"""
            Today is @{dateformat(today())} which is @{weekdayname(today())} => Today is 2024-10-04 which is Friday
            Date: @{dateformat(0 + ${days_offset}, "long")} => Date: April 11, 1970
            In @{format(${days_offset})} days: @{dateformat(today() + ${days_offset})} => In 100.00 days: 2025-01-12
            @{upper(weekdayname(today()))} => FRIDAY
            @{lower(dateformat(today(), "long"))} => october 4, 2024
            Start: @{dateformat(0)} End: @{dateformat(365)} Duration: @{365 - 0} days => Start: 1970-01-01 End: 1971-01-01 Duration: 365 days
            """,
        "days_offset" to Value.Number(100.0),
    )
}
