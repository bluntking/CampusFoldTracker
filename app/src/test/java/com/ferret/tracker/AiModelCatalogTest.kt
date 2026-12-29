package com.ferret.tracker

import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.ferret.tracker.ai.AiModelCatalog
import com.ferret.tracker.ai.AiModelStatus
import com.ferret.tracker.ai.LocalAiManager
import com.ferret.tracker.data.pref.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AiModelCatalogTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    private class FakeAiContext(
        private val rootDir: File,
        private val prefsByName: MutableMap<String, InMemorySharedPreferences> = mutableMapOf()
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            return prefsByName.getOrPut(name) { InMemorySharedPreferences() }
        }
    }

    @Test
    fun testModelCatalogIsQwenOnlyAndOrderedByPreference() {
        assertEquals(
            listOf(AiModelCatalog.QWEN_1_5B, AiModelCatalog.QWEN_0_5B),
            AiModelCatalog.ALL_MODELS
        )
        val models = AiModelCatalog.ALL_MODELS.sortedBy { it.preferenceRank }
        assertEquals(2, models.size)
        assertEquals("Qwen 2.5 1.5B must be top preference (rank 1)", "qwen2.5_1.5b", models[0].id)
        assertEquals("Qwen 2.5 0.5B must be second preference (rank 2)", "qwen2.5_0.5b", models[1].id)
        assertTrue(
            "Catalog must exclusively expose Qwen 2.5 models",
            AiModelCatalog.ALL_MODELS.all {
                it.id.startsWith("qwen2.5_") &&
                    it.displayName.startsWith("Qwen 2.5") &&
                    it.repo.startsWith("litert-community/Qwen2.5-")
            }
        )
    }

    @Test
    fun testQwen15BModelIntegrityConfig() {
        val qwen15 = AiModelCatalog.QWEN_1_5B
        assertTrue("Qwen 1.5B must have usable .litertlm on main branch", qwen15.hasLitertlmOnMain)
        assertFalse("Qwen 1.5B is non-gated and supports anonymous download", qwen15.isGated)
        assertEquals("c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e", qwen15.pinnedSha256)
        assertEquals(1_597_922_856L, qwen15.expectedSizeBytes)
        assertTrue("Download URL must point to litert-community main branch .litertlm file",
            qwen15.downloadUrl.endsWith("Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"))
    }

    @Test
    fun testQwen05BMainBranchLitertlmVerification() {
        val qwen05 = AiModelCatalog.QWEN_0_5B
        assertFalse("Qwen 0.5B does not have .litertlm file on main branch (only .task/.tflite)", qwen05.hasLitertlmOnMain)
        assertFalse("Qwen 0.5B must not be gated", qwen05.isGated)
    }

    @Test
    fun testRamValidationAndRecommendationEligibility() {
        val mem8Gb = ActivityManager.MemoryInfo().apply {
            totalMem = 8L * 1024L * 1024L * 1024L // 8 GB
            availMem = 3L * 1024L * 1024L * 1024L // 3 GB
            lowMemory = false
        }

        assertTrue("8GB device with 3GB free should be able to run Qwen 1.5B",
            AiModelCatalog.canDeviceRun(mem8Gb, AiModelCatalog.QWEN_1_5B))
        assertTrue("8GB device with 3GB free should be able to run Qwen 0.5B",
            AiModelCatalog.canDeviceRun(mem8Gb, AiModelCatalog.QWEN_0_5B))

        val lowMem4Gb = ActivityManager.MemoryInfo().apply {
            totalMem = 4L * 1024L * 1024L * 1024L // 4 GB
            availMem = 1_500L * 1024L * 1024L     // 1.5 GB
            lowMemory = false
        }

        assertFalse("4GB device should NOT be recommended Qwen 1.5B",
            AiModelCatalog.canDeviceRun(lowMem4Gb, AiModelCatalog.QWEN_1_5B))
        assertTrue("4GB device with 1.5GB free meets Qwen 0.5B RAM threshold",
            AiModelCatalog.canDeviceRun(lowMem4Gb, AiModelCatalog.QWEN_0_5B))

        val flaggedLowMem = ActivityManager.MemoryInfo().apply {
            totalMem = 8L * 1024L * 1024L * 1024L
            availMem = 3L * 1024L * 1024L * 1024L
            lowMemory = true
        }
        assertFalse("Devices in lowMemory state must not run Qwen 1.5B",
            AiModelCatalog.canDeviceRun(flaggedLowMem, AiModelCatalog.QWEN_1_5B))
    }

    @Test
    fun testRecommendModelAndSupportedModelsReturnNullOrEmptyWhenRamInsufficient() {
        val tempDir = Files.createTempDirectory("ai_catalog_rec_test").toFile()
        try {
            val ctx = FakeAiContext(tempDir)
            assertNull("recommendModel must return null when device RAM is insufficient", AiModelCatalog.recommendModel(ctx))
            assertTrue(
                "getSupportedModelsForDevice must be empty when device RAM is insufficient",
                AiModelCatalog.getSupportedModelsForDevice(ctx).isEmpty()
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testEnsureEngineLoadedCleansUpMissingAndUnsupportedModelPaths(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("ai_stale_path_test").toFile()
        try {
            val ctx = FakeAiContext(tempDir)
            val dataStore = AppPreferences(ctx)
            val aiPrefs = ctx.getSharedPreferences("ferret_ai_prefs", Context.MODE_PRIVATE)

            // 1. Missing model file on disk
            val missingPath = File(tempDir, "llm_models/missing_model.litertlm").absolutePath
            dataStore.setSavedAiModelPath(missingPath)
            aiPrefs.edit()
                .putString("saved_model_path", missingPath)
                .putString("saved_model_name", "Removed Model")
                .commit()

            val loadedMissing = LocalAiManager.ensureEngineLoaded(ctx)
            assertFalse("Missing model file must return false cleanly", loadedMissing)
            assertNull("Stale DataStore model path must be cleared", dataStore.getSavedAiModelPathSync())
            assertNull("Stale SharedPreferences model path must be cleared", aiPrefs.getString("saved_model_path", null))
            assertNull("Stale SharedPreferences model name must be cleared", aiPrefs.getString("saved_model_name", null))
            assertFalse(LocalAiManager.modelStatus.value is AiModelStatus.Ready)

            // 2. Existing file with unsupported extension
            val unsupportedFile = File(tempDir, "unsupported.gguf").apply { writeText("stub") }
            dataStore.setSavedAiModelPath(unsupportedFile.absolutePath)
            aiPrefs.edit()
                .putString("saved_model_path", unsupportedFile.absolutePath)
                .putString("saved_model_name", "Unsupported GGUF")
                .commit()

            val loadedUnsupported = LocalAiManager.ensureEngineLoaded(ctx)
            assertFalse("Unsupported extension must return false cleanly", loadedUnsupported)
            assertNull("Unsupported DataStore model path must be cleared", dataStore.getSavedAiModelPathSync())
            assertNull("Unsupported SharedPreferences model path must be cleared", aiPrefs.getString("saved_model_path", null))
            assertNull("Unsupported SharedPreferences model name must be cleared", aiPrefs.getString("saved_model_name", null))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
