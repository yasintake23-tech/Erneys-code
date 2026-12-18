package com.erneys.code

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

@RunWith(AndroidJUnit4::class)
class SymbolIndexDeviceTest {
    @Test fun syntaxAndPersistentIndexReflectEdits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = File(context.cacheDir, "symbol-test-" + id()).apply { mkdirs() }
        try {
            val ws = Workspace(File(base, "projects"), File(base, "private"))
            ws.create("demo")
            ws.write("demo", "Main.kt", null, "class Example { fun target() = 1 }")
            val index = PersistentSymbolIndex(ws, "demo")
            assertTrue(index.search("target", "", EmptyCoroutineContext).rows.any { it.contains("target") })
            val reopened = PersistentSymbolIndex(ws, "demo")
            assertTrue(reopened.search("Example", "", EmptyCoroutineContext).rows.isNotEmpty())
            ws.write("demo", "Main.kt", "class Example { fun target() = 1 }", "class Other { fun replacement() = 2 }")
            reopened.invalidate()
            assertTrue(reopened.search("target", "", EmptyCoroutineContext).rows.isEmpty())
            assertTrue(reopened.search("replacement", "", EmptyCoroutineContext).rows.isNotEmpty())
        } finally { base.deleteRecursively() }
    }
}
