package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*

class V15ExactIdeasTest {
    @Test fun crlfAndRelocatedUniqueHunk() {
        val source = "one\r\nextra\r\ntwo\r\nthree\r\n"
        assertEquals("one\r\nextra\r\nchanged\r\nthree\r\n", applyExactPatch(source, "@@ -2 +2 @@\n-two\n+changed"))
        assertEquals("one\r\nextra\r\nnew\r\nline\r\nthree\r\n", exactReplacement(source, "two", "new\nline"))
    }
    @Test fun codexWrapperAndAmbiguity() {
        val patch = "*** Begin Patch\n*** Update File: a.xml\n@@\n-old\n+new\n*** End Patch"
        assertEquals("new\n", applyExactPatch("old\n", patch, "a.xml"))
        assertTrue(runCatching { applyExactPatch("old\nold\n", patch, "a.xml") }.isFailure)
        assertTrue(runCatching { applyExactPatch("old\n", patch, "b.xml") }.isFailure)
    }
    @Test fun typedArgumentsAndAliasesAreNotDestructive() {
        val args = normalizeWorkspaceArguments("write_file", buildJsonObject { put("file_path", "a.xml"); put("content", "x"); put("offset", 3) })
        assertEquals("a.xml", args.str("path")); assertEquals("x", args.str("text")); assertTrue(args["offset"]!!.jsonPrimitive.isString)
        assertFalse("text" in normalizeWorkspaceArguments("write_file", buildJsonObject { put("path", "a") }))
    }
    @Test fun generatedIdeasAreValidatedAndDeduplicated() {
        val raw = """[{"title":"Existing","prompt":"Implement a concrete feature"},{"title":"New feature","prompt":"Implement the project feature safely"},{"title":"new FEATURE","prompt":"Duplicate idea must be rejected"},{"title":"Other idea","prompt":"Add a targeted regression test"}]"""
        assertEquals(listOf("New feature", "Other idea"), parseGeneratedIdeas(raw, listOf("existing")).map { it.title })
    }
}
