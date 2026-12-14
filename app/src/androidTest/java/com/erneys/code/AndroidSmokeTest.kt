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
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSmokeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun usageMigrationRetainsExistingData() = runBlocking {
        val name = "migration-smoke"
        context.deleteDatabase(name)
        val fixture = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.erneys.code.IdeDatabase/1.json").bufferedReader().use { it.readText() }
        val schema = json.parseToJsonElement(fixture).jsonObject.child("database")
        context.openOrCreateDatabase(name, 0, null).use { original ->
            schema.arr("entities").map { it.jsonObject }.forEach { table ->
                original.execSQL(table.str("createSql").replace("\${TABLE_NAME}", table.str("tableName")))
                table.arr("indices").map { it.jsonObject }.forEach { index ->
                    original.execSQL(index.str("createSql").replace("\${TABLE_NAME}", table.str("tableName")))
                }
            }
            original.execSQL("INSERT INTO usage (provider,model,input,output,cached,usd,timestamp) VALUES ('BEDROCK','fixture',100,40,10,0.01,10)")
            original.execSQL("INSERT INTO conversations (id,title,archived,created,summary) VALUES ('old','Existing conversation',0,1,'')")
            original.execSQL("INSERT INTO messages (conversationId,role,body,created) VALUES ('old','user','Existing message',1)")
            original.version = 1
        }
        val updated = Room.databaseBuilder(context, IdeDatabase::class.java, name).addMigrations(usageMigration, workspaceMigration, analyticsMigration).build()
        try {
            val amount = withContext(Dispatchers.IO) { updated.dao().allUsage().first().single() }
            assertEquals(100L, amount.input)
            assertNull(amount.profileId)
            assertEquals(0L, amount.reasoning)
            val saved = updated.dao().messages("old").first().single()
            assertEquals("Existing message", saved.body)
            assertFalse(saved.bookmarked)
            assertTrue(saved.attachments.isEmpty())
        } finally {
            updated.close()
            context.deleteDatabase(name)
        }
        Unit
    }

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
            written.dao().append(Message(thread.id, "user", "Saved locally", bookmarked = true))
        } finally {
            written.close()
        }
        val reopened = Room.databaseBuilder(context, IdeDatabase::class.java, name).build()
        try {
            val message = reopened.dao().messages(thread.id).first().single()
            assertEquals("Saved locally", message.body)
            assertTrue(message.bookmarked)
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
