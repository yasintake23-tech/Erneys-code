package com.erneys.code

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V11UiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @After fun resetLocale() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        }
    }

    @Test fun turkishNavigationAndUnifiedModes() {
        compose.runOnUiThread { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("tr")) }
        compose.waitUntil(12_000) { compose.onAllNodesWithText("Yapay Zekâ", substring = false).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Yapay Zekâ", substring = false).onLast().performClick()
        compose.onNodeWithText("Otomatik ▾").performClick()
        compose.onNodeWithText("Planla", substring = false).performClick()
        compose.onNodeWithText("Planla ▾").assertExists()
        compose.onNodeWithText("Yeni sohbet", substring = false).assertExists()
        compose.onNodeWithContentDescription("Ek veya proje bağlamı ekle").performClick()
        compose.onNodeWithText("Fotoğraf galerisi").assertExists()
        capture("06-ai-attachments-tr")
    }

    @Test fun captureCoreScreens() {
        fun navigate(page: Page) {
            compose.activityRule.scenario.onActivity { activity ->
                ViewModelProvider(activity)[IdeModel::class.java].page.value = page
            }
            compose.waitForIdle()
        }
        capture("01-home")
        navigate(Page.PROJECTS)
        capture("02-projects")
        compose.activityRule.scenario.onActivity { activity ->
            ViewModelProvider(activity)[IdeModel::class.java].createProject("Screenshot Workspace " + id().take(6))
        }
        compose.waitUntil(12_000) { compose.onAllNodesWithText("New file").fetchSemanticsNodes().isNotEmpty() }
        compose.activityRule.scenario.onActivity { activity ->
            val vm = ViewModelProvider(activity)[IdeModel::class.java]
            vm.createPath("Workspace.kt", false)
        }
        compose.waitUntil(12_000) { compose.onAllNodesWithText("Workspace.kt").fetchSemanticsNodes().isNotEmpty() }
        capture("03-file-explorer")
        compose.onNodeWithText("Workspace.kt").performClick()
        compose.waitUntil(12_000) { compose.onAllNodesWithText("Find / settings").fetchSemanticsNodes().isNotEmpty() }
        capture("04-editor")
        navigate(Page.CHAT)
        capture("05-ai-conversation")
        navigate(Page.SETTINGS)
        capture("07-settings")
        compose.onNodeWithText("Add provider profile").performClick()
        compose.onNodeWithText("Provider setup").assertExists()
        capture("08-provider-setup")
        navigate(Page.GITHUB)
        capture("09-github-connection")
        navigate(Page.ACTIONS)
        capture("10-activity")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val media = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ERNEYS-CODE-Screenshots")
        }
        try {
            val uri = requireNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, media))
            context.contentResolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                ?: error("Screenshot export failed")
        } finally {
            bitmap.recycle()
        }
    }
}
