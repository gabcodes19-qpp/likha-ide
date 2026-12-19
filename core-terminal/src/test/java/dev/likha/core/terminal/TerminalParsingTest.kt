package dev.likha.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalParsingTest {

    @Test
    fun ansiParserHandlesBasicColorsAndStyles() {
        val line = AnsiParser.parse("\u001B[31merror\u001B[0m plain \u001B[1;4mbold\u001B[0m")
        assertEquals("error plain bold", line.text)
        assertEquals(3, line.segments.size)
        val red = line.segments[0]
        assertEquals(0xFFFF6B6B.toInt(), red.foreground)
        assertNull(line.segments[1].foreground)
        assertTrue(line.segments[2].bold)
        assertTrue(line.segments[2].underline)
    }

    @Test
    fun ansiParserSupports256AndTrueColor() {
        val line = AnsiParser.parse("\u001B[38;5;196mX\u001B[38;2;1;2;3mY\u001B[0m")
        assertEquals("XY", line.text)
        assertEquals(0xFFFF0000.toInt(), line.segments[0].foreground)
        assertEquals(0xFF010203.toInt(), line.segments[1].foreground)
    }

    @Test
    fun ansiParserStripsControlSequencesAndBackspace() {
        assertEquals("acd", AnsiParser.strip("\u001B]0;title\u0007ab\u0008c\u001B[2Kd"))
        assertEquals("plain", AnsiParser.strip("plain"))
    }

    @Test
    fun logcatParserReadsThreadTimeAndBriefFormats() {
        val threadTime = LogcatParser.parse("12-19 11:22:33.456  1234  5678 I LikhaTag: hello world")
        assertEquals("11:22:33.456", threadTime.timestamp)
        assertEquals(1234, threadTime.pid)
        assertEquals(5678, threadTime.tid)
        assertEquals('I', threadTime.level)
        assertEquals("LikhaTag", threadTime.tag)
        assertEquals("hello world", threadTime.message)

        val brief = LogcatParser.parse("W/Other(  42): warned")
        assertEquals('W', brief.level)
        assertEquals(42, brief.pid)
        assertEquals("Other", brief.tag)
        assertEquals("warned", brief.message)

        val raw = LogcatParser.parse("--------- beginning of main")
        assertNull(raw.level)
        assertEquals("--------- beginning of main", raw.message)
    }

    @Test
    fun logcatFilterMatchesPidTagLevelSearchAndRegex() {
        val info = LogcatParser.parse("12-19 11:22:33.456  1234  5678 I LikhaTag: hello world 42")
        val debug = LogcatParser.parse("12-19 11:22:33.457  1234  5678 D LikhaTag: noisy debug")
        val error = LogcatParser.parse("12-19 11:22:33.458  9999  1111 E Other: failure in 42")
        val filter = LogcatFilter(pid = 1234, tag = "likha", minLevel = 'I', search = "hello", regex = false)
        assertTrue(filter.accept(info))
        assertFalse(filter.accept(debug))
        assertFalse(filter.accept(error))
        assertTrue(LogcatFilter(minLevel = 'W').accept(error))
        assertFalse(LogcatFilter(minLevel = 'W').accept(info))
        assertTrue(LogcatFilter(search = "42").accept(info))
        assertTrue(LogcatFilter(search = "\\d+", regex = true).accept(error))
        assertTrue(LogcatFilter(minLevel = 'V').accept(LogcatParser.parse("not a logcat line")))
    }
}
