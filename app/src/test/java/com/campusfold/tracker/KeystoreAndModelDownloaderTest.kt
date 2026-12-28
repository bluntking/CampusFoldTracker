package com.campusfold.tracker

import android.content.Context
import android.content.ContextWrapper
import com.campusfold.tracker.ai.AiModelCatalog
import com.campusfold.tracker.ai.AiModelInfo
import com.campusfold.tracker.ai.ModelDownloader
import com.campusfold.tracker.data.security.KeystoreHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

class KeystoreAndModelDownloaderTest {

    private class FakeFilesContext(private val rootDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = rootDir
    }

    // ─── KeystoreHelper fail-closed tests ─────────────────────────────────────

    @Test
    fun `decrypt returns null for null, empty, or PLAIN prefix payloads`() {
        assertNull(KeystoreHelper.decrypt(null))
        assertNull(KeystoreHelper.decrypt(""))
        assertNull(KeystoreHelper.decrypt("PLAIN:my_secret_app_password"))
    }

    @Test
    fun `decrypt returns null for malformed or invalid IV length payloads`() {
        assertNull(KeystoreHelper.decrypt("not-valid-base64!!!"))
        assertNull(KeystoreHelper.decrypt(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))))

        // ivLength = 0 instead of 12
        val zeroIv = ByteBuffer.allocate(20).put(0.toByte()).array()
        assertNull(KeystoreHelper.decrypt(Base64.getEncoder().encodeToString(zeroIv)))

        // ivLength = 4 instead of 12
        val shortIv = ByteBuffer.allocate(24).put(4.toByte()).array()
        assertNull(KeystoreHelper.decrypt(Base64.getEncoder().encodeToString(shortIv)))
    }

    @Test
    fun `encrypt fails closed with SecurityException when AndroidKeyStore is unavailable`() {
        var threwSecurityException = false
        try {
            KeystoreHelper.encrypt("sensitive_password")
        } catch (e: SecurityException) {
            threwSecurityException = true
        }
        assertTrue("Expected SecurityException when AndroidKeyStore is unavailable", threwSecurityException)
    }

    @Test
    fun `encrypt returns empty string for empty input`() {
        assertEquals("", KeystoreHelper.encrypt(""))
    }

    // ─── ModelDownloader fail-closed & verification tests ─────────────────────

    @Test
    fun `downloadModel fails closed when pinnedSha256 is blank`() = runBlocking {
        val tempDir = Files.createTempDirectory("model_dl_test").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val unpinnedModel = AiModelCatalog.QWEN_0_5B.copy(pinnedSha256 = "")
            val result = ModelDownloader.downloadModel(ctx, unpinnedModel) { _, _, _ -> }
            assertTrue("Expected downloadModel to fail closed on blank SHA-256", result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityException)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `downloadModel rejects non-HTTPS and untrusted host URLs`() = runBlocking {
        val tempDir = Files.createTempDirectory("model_url_test").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val httpModel = AiModelCatalog.QWEN_1_5B.copy(
                id = "test_http",
                displayName = "Test HTTP",
                fileName = "test.task",
                downloadUrl = "http://huggingface.co/test/test.task",
                expectedSizeBytes = 0L,
                pinnedSha256 = "0".repeat(64)
            )
            val httpResult = ModelDownloader.downloadModel(ctx, httpModel) { _, _, _ -> }
            assertTrue("Expected HTTP URL to be rejected", httpResult.isFailure)
            assertTrue(httpResult.exceptionOrNull() is SecurityException)

            val evilHostModel = httpModel.copy(
                id = "test_evil",
                downloadUrl = "https://evil.example.com/test.task"
            )
            val evilResult = ModelDownloader.downloadModel(ctx, evilHostModel) { _, _, _ -> }
            assertTrue("Expected untrusted host to be rejected", evilResult.isFailure)
            assertTrue(evilResult.exceptionOrNull() is SecurityException)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `downloadModel returns cached file when pinnedSha256 matches`() = runBlocking {
        val tempDir = Files.createTempDirectory("model_cache_test").toFile()
        try {
            val ctx = FakeFilesContext(tempDir)
            val modelsDir = File(tempDir, "llm_models").apply { mkdirs() }
            val file = File(modelsDir, "cached.task")
            val content = "fake-litert-model-bytes".toByteArray()
            file.writeBytes(content)
            val sha256 = MessageDigest.getInstance("SHA-256")
                .digest(content)
                .joinToString("") { "%02x".format(it) }

            val model = AiModelCatalog.QWEN_1_5B.copy(
                id = "cached",
                displayName = "Cached Model",
                fileName = "cached.task",
                downloadUrl = "https://huggingface.co/litert-community/test/resolve/main/cached.task",
                expectedSizeBytes = content.size.toLong(),
                pinnedSha256 = sha256
            )

            val result = ModelDownloader.downloadModel(ctx, model) { _, _, _ -> }
            assertTrue("Expected cached verified model to succeed", result.isSuccess)
            assertEquals(file.absolutePath, result.getOrNull()?.absolutePath)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
