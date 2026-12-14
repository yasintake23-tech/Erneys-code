package com.erneys.code

import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSmokeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun launchAndRecreateActivity() {
        ActivityScenario.launch(MainActivity::class.java).use { it.recreate() }
    }

    @Test fun roomSurvivesDatabaseReopenAndVaultDoesNotStorePlaintext() = runBlocking {
        val name = "instrumentation.db"
        context.deleteDatabase(name)
        val thread = Conversation(title = "Persistence smoke test")
        val written = Room.databaseBuilder(context, IdeDatabase::class.java, name).build()
        try {
            written.dao().save(thread)
            written.dao().append(Message(thread.id, "user", "Saved locally"))
        } finally {
            written.close()
        }
        val reopened = Room.databaseBuilder(context, IdeDatabase::class.java, name).build()
        try {
            assertEquals("Saved locally", reopened.dao().messages(thread.id).first().single().body)
        } finally {
            reopened.close()
        }
        context.deleteDatabase(name)
        val vault = Vault(context)
        val secret = "ABS-instrumentation-secret"
        vault.put("instrumentation", secret)
        assertEquals(secret, Vault(context).get("instrumentation"))
        assertFalse(context.getSharedPreferences("vault", 0).all.values.any { it.toString().contains(secret) })
        vault.remove("instrumentation")
        assertEquals("", vault.get("instrumentation"))
    }

    @Test fun genuineCodexLoadsInitializesAndStartsThread() = runBlocking {
        val binary = CodexRuntime.executable(context)
        assertTrue("The APK must contain an executable App Server for the emulator ABI", binary.canExecute())
        val settings = ProviderSettings(provider = Provider.OPENAI, protocol = Protocol.RESPONSES, model = "gpt-5.1-codex")
        val runtime = withContext(Dispatchers.IO) {
            CodexRuntime.start(context, this@runBlocking, ProviderProfile(settings = settings),
                ProfileSecret("instrumentation-unused")) { _, _ -> buildJsonObject {} }
        }
        runtime.use {
            val init = it.rpc.initialize()
            assertEquals("android", init.str("platformOs"))
            assertTrue(init.str("userAgent").contains("/0.115.0"))
            assertTrue(it.thread(null, settings, kotlinx.serialization.json.buildJsonArray {}).str("id").isNotBlank())
        }
    }
}
