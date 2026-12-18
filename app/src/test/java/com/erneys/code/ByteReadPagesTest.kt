package com.erneys.code

import org.junit.Assert.*
import org.junit.Test

class ByteReadPagesTest {
    @Test fun sharedBudgetUsesSpareCapacity() {
        assertEquals(listOf(100, 900, 1000), allocateReadBytes(listOf(100, 900, 2000), 2000))
        assertEquals(listOf(0, 500), allocateReadBytes(listOf(0, 900), 500))
    }
    @Test fun explicitEofAndUtf8Boundary() {
        val page = textBytePage("abcéxyz", 3, 1)
        assertEquals("é", page.text)
        assertEquals(5L, page.end)
        assertFalse(page.eof)
        val last = textBytePage("abcéxyz", page.end, 20)
        assertTrue(last.eof)
        assertFalse(last.complete)
        assertEquals("xyz", last.text)
        assertTrue(textBytePage("abc", 3, 10).eof)
    }
}
