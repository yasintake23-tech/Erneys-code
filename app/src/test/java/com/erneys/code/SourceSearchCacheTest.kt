package com.erneys.code

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

class SourceSearchCacheTest {
    @Test fun cacheInvalidatesAfterChangeAndBoundsHits() {
        val file = File.createTempFile("source-cache", ".kt")
        val cache = SourceSearchCache()
        try {
            file.writeText("class First\nfun target() = 1\n")
            assertEquals(listOf("a.kt:2: fun target() = 1"), cache.matches(file, "a.kt", "target", EmptyCoroutineContext))
            assertEquals(listOf("a.kt:1: class First"), cache.matches(file, "a.kt", "first", EmptyCoroutineContext))
            file.writeText("fun differentTarget() = 12345\n")
            assertEquals(listOf("a.kt:1: fun differentTarget() = 12345"), cache.matches(file, "a.kt", "target", EmptyCoroutineContext))
            file.writeText((1..120).joinToString("\n") { "target $it" })
            assertEquals(100, cache.matches(file, "a.kt", "target", EmptyCoroutineContext).size)
            cache.clear()
            assertEquals(100, cache.matches(file, "a.kt", "target", EmptyCoroutineContext).size)
        } finally { file.delete() }
    }
}
