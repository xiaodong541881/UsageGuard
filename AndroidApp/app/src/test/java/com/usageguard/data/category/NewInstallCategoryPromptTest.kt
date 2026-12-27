package com.usageguard.data.category

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.usageguard.data.db.AppCategoryAssignment
import com.usageguard.data.db.AppDatabase
import com.usageguard.data.db.UsageDao
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewInstallCategoryPromptTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: UsageDao

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        dao = db.usageDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `add remove clear`() {
        NewInstallCategoryPrompt.add(context, "com.b")
        NewInstallCategoryPrompt.add(context, "com.a")
        NewInstallCategoryPrompt.add(context, "com.a")
        val prefs = context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals(setOf("com.a", "com.b"), prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()))

        NewInstallCategoryPrompt.remove(context, "com.a")
        assertEquals(setOf("com.b"), prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()))
        NewInstallCategoryPrompt.remove(context, "com.b")
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().isEmpty())

        NewInstallCategoryPrompt.add(context, "com.c")
        NewInstallCategoryPrompt.clear(context)
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().isEmpty())
    }

    @Test
    fun `scan baseline is fixed once and can advance`() {
        val first = NewInstallCategoryPrompt.ensureScanBaseline(context, 1000L)
        val second = NewInstallCategoryPrompt.ensureScanBaseline(context, 2000L)
        assertEquals(first, second)
        NewInstallCategoryPrompt.setScanBaseline(context, 3000L)
        assertEquals(3000L, NewInstallCategoryPrompt.ensureScanBaseline(context, 4000L))
    }

    @Test
    fun `unclassified new install is auto assigned and queued for prompt`() = runBlocking {
        AppInstallClassifier.assignAndPromptIfNeeded(
            context, dao, "com.example.unknowntool", null, 5000L,
        )
        assertEquals(CategoryIds.UNCLASSIFIED, dao.categoryAssignmentOf("com.example.unknowntool")?.categoryId)
        val prefs = context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().contains("com.example.unknowntool"))
    }

    @Test
    fun `matched new install is auto assigned without prompt`() = runBlocking {
        AppInstallClassifier.assignAndPromptIfNeeded(
            context, dao, "com.example.musicplayer", null, 5000L,
        )
        assertEquals(CategoryIds.MUSIC, dao.categoryAssignmentOf("com.example.musicplayer")?.categoryId)
        val prefs = context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
        assertFalse(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().contains("com.example.musicplayer"))
    }

    @Test
    fun `existing manual category is preserved without prompt`() = runBlocking {
        dao.upsertCategoryAssignment(AppCategoryAssignment("com.example.manual", CategoryIds.WORK, "MANUAL", 1000L))
        AppInstallClassifier.assignAndPromptIfNeeded(
            context, dao, "com.example.manual", null, 5000L, allowExistingUnclassified = true,
        )
        assertEquals(CategoryIds.WORK, dao.categoryAssignmentOf("com.example.manual")?.categoryId)
        val prefs = context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().isEmpty())
    }

    @Test
    fun `existing unclassified category only prompts during reconciliation`() = runBlocking {
        dao.upsertCategoryAssignment(AppCategoryAssignment("com.example.old", CategoryIds.UNCLASSIFIED, "SYSTEM_AUTO", 1000L))
        AppInstallClassifier.assignAndPromptIfNeeded(context, dao, "com.example.old", null, 5000L)
        val prefs = context.getSharedPreferences(NewInstallCategoryPrompt.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().isEmpty())

        AppInstallClassifier.assignAndPromptIfNeeded(
            context, dao, "com.example.old", null, 6000L, allowExistingUnclassified = true,
        )
        assertTrue(prefs.getStringSet(NewInstallCategoryPrompt.KEY_PKGS, emptySet()).orEmpty().contains("com.example.old"))
    }
}