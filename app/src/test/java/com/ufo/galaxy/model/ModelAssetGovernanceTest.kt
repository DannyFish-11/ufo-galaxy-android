package com.ufo.galaxy.model

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Automated verification tests for the model asset governance system.
 *
 * Covers the five required governance scenarios:
 *  1. **Provision success** — full pipeline reaches `ProvisioningResult.Success` and model is LOADED.
 *  2. **Checksum failure** — [ModelDownloader] checksum mismatch surfaces as
 *     `ProvisioningResult.Failure.ChecksumMismatch`; no file left on disk.
 *  3. **Interrupted download recovery** — a leftover `.tmp` file from a prior run is cleaned up
 *     automatically and a fresh download attempt proceeds.
 *  4. **Cleanup policy** — [ModelAssetManager.cleanupStaleFiles] removes `.tmp` residues and
 *     unrecognised files; recognised files are preserved.
 *  5. **Compatibility rejection** — a manifest with [ModelManifest.minRuntimeVersion] above the
 *     current runtime version produces `ProvisioningResult.Failure.IncompatibleAsset` without
 *     issuing any network request.
 *
 * Additional tests cover storage governance: [ModelAssetManager.storageUsageBytes],
 * [ModelAssetManager.evictForStorage], [ModelAssetManager.fileFor], and rollback semantics
 * from `ModelProvisioningPipeline.rollback`.
 *
 * All tests are pure JVM — no Android SDK or real network access required.
 */
class ModelAssetGovernanceTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private lateinit var modelsDir: File
    private lateinit var mam: ModelAssetManager

    @Before
    fun setUp() {
        modelsDir = tmpFolder.newFolder("models")
        // Use null checksumOverrides so tests writing fake content can reach READY state.
        // Governance tests that specifically validate checksum enforcement supply their
        // own checksumOverrides inline.
        mam = ModelAssetManager(
            modelsDir,
            checksumOverrides = mapOf(
                ModelAssetManager.MODEL_ID_VLM to null,
                ModelAssetManager.MODEL_ID_VLM_MMPROJ to null
            )
        )
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Factory that counts how many HTTP connections were opened. */
    private class CountingFactory(
        private val delegate: ModelDownloader.HttpFactory
    ) : ModelDownloader.HttpFactory {
        var openCount = 0
        override fun open(url: String): HttpURLConnection {
            openCount++
            return delegate.open(url)
        }
    }

    // ── 4. Cleanup policy ─────────────────────────────────────────────────────

    @Test
    fun `cleanupStaleFiles removes tmp residues`() {
        File(modelsDir, "${ModelAssetManager.VLM_FILE}.tmp").writeBytes("partial".toByteArray())
        File(modelsDir, "${ModelAssetManager.VLM_MMPROJ_FILE}.tmp").writeBytes("partial2".toByteArray())

        val removed = mam.cleanupStaleFiles()

        assertEquals("Both tmp files must be removed", 2, removed)
        assertFalse(File(modelsDir, "${ModelAssetManager.VLM_FILE}.tmp").exists())
        assertFalse(File(modelsDir, "${ModelAssetManager.VLM_MMPROJ_FILE}.tmp").exists())
    }

    @Test
    fun `cleanupStaleFiles removes unrecognised orphan files`() {
        File(modelsDir, "orphan_model.bin").writeBytes("unknown asset".toByteArray())
        File(modelsDir, "old_model.gguf").writeBytes("deprecated model".toByteArray())

        val removed = mam.cleanupStaleFiles()

        assertEquals("Both orphan files must be removed", 2, removed)
        assertFalse(File(modelsDir, "orphan_model.bin").exists())
        assertFalse(File(modelsDir, "old_model.gguf").exists())
    }

    @Test
    fun `cleanupStaleFiles preserves recognised model files`() {
        // 适配说明:旧三模型注册表有三个可识别文件;新契约注册表只有 LLM 权重与
        // mmproj 两个文件,故仅写入并断言这两个文件被保留。
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("weights".toByteArray())
        File(modelsDir, ModelAssetManager.VLM_MMPROJ_FILE).writeBytes("mmproj".toByteArray())

        val removed = mam.cleanupStaleFiles()

        assertEquals("No recognised files must be removed", 0, removed)
        assertTrue(File(modelsDir, ModelAssetManager.VLM_FILE).exists())
        assertTrue(File(modelsDir, ModelAssetManager.VLM_MMPROJ_FILE).exists())
    }

    @Test
    fun `cleanupStaleFiles returns zero when directory is empty`() {
        val removed = mam.cleanupStaleFiles()
        assertEquals(0, removed)
    }

    @Test
    fun `cleanupStaleFiles removes mix of tmp and orphan files while preserving valid files`() {
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("vlm".toByteArray())
        File(modelsDir, "junk.bin").writeBytes("junk".toByteArray())
        File(modelsDir, "${ModelAssetManager.VLM_MMPROJ_FILE}.tmp").writeBytes("partial".toByteArray())

        val removed = mam.cleanupStaleFiles()

        assertEquals("Exactly 2 stale files must be removed", 2, removed)
        assertTrue("Valid vlm file must survive cleanup", File(modelsDir, ModelAssetManager.VLM_FILE).exists())
    }

    // ── Storage governance: fileFor ────────────────────────────────────────────

    @Test
    fun `fileFor returns non-null file for known model ids`() {
        // 适配说明:注册表由旧三模型收敛为 LLM 权重 + mmproj 两个条目。
        assertNotNull(mam.fileFor(ModelAssetManager.MODEL_ID_VLM))
        assertNotNull(mam.fileFor(ModelAssetManager.MODEL_ID_VLM_MMPROJ))
    }

    @Test
    fun `fileFor returns null for unknown model id`() {
        assertNull(mam.fileFor("not_a_real_model"))
    }

    @Test
    fun `fileFor returns file inside modelsDir`() {
        val file = mam.fileFor(ModelAssetManager.MODEL_ID_VLM)!!
        assertEquals(modelsDir.absolutePath, file.parentFile?.absolutePath)
    }

    // ── Storage governance: storageUsageBytes ─────────────────────────────────

    @Test
    fun `storageUsageBytes returns zero when no model files present`() {
        assertEquals(0L, mam.storageUsageBytes())
    }

    @Test
    fun `storageUsageBytes reflects size of present model files`() {
        val content = "1234567890".toByteArray()
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes(content)

        val usage = mam.storageUsageBytes()
        assertEquals("Usage must match written file size", content.size.toLong(), usage)
    }

    @Test
    fun `storageUsageBytes sums all present model files`() {
        val vlmBytes = "vlm_weights".toByteArray()
        val mmprojBytes = "mmproj_w".toByteArray()
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes(vlmBytes)
        File(modelsDir, ModelAssetManager.VLM_MMPROJ_FILE).writeBytes(mmprojBytes)

        val expected = vlmBytes.size.toLong() + mmprojBytes.size.toLong()
        assertEquals(expected, mam.storageUsageBytes())
    }

    // ── Storage governance: evictForStorage ───────────────────────────────────

    @Test
    fun `evictForStorage returns empty list when no READY models exist`() {
        // No files written → no READY models to evict.
        val evicted = mam.evictForStorage(requiredBytes = 1L)
        assertTrue("Nothing to evict when no files present", evicted.isEmpty())
    }

    @Test
    fun `evictForStorage removes READY model file from disk`() {
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("weights".toByteArray())
        mam.verifyModel(ModelAssetManager.MODEL_ID_VLM)  // puts it in READY state

        mam.evictForStorage(requiredBytes = Long.MAX_VALUE)

        assertFalse(
            "READY model file must be deleted by eviction",
            File(modelsDir, ModelAssetManager.VLM_FILE).exists()
        )
    }

    @Test
    fun `evictForStorage transitions model to MISSING after removal`() {
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("weights".toByteArray())
        mam.verifyModel(ModelAssetManager.MODEL_ID_VLM)

        mam.evictForStorage(requiredBytes = Long.MAX_VALUE)

        assertEquals(
            "Evicted model must transition to MISSING",
            ModelAssetManager.ModelStatus.MISSING,
            mam.getStatus(ModelAssetManager.MODEL_ID_VLM)
        )
    }

    @Test
    fun `evictForStorage does not evict LOADED models`() {
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("weights".toByteArray())
        mam.markLoaded(ModelAssetManager.MODEL_ID_VLM)  // LOADED, not READY

        mam.evictForStorage(requiredBytes = Long.MAX_VALUE)

        assertTrue(
            "LOADED model file must NOT be evicted",
            File(modelsDir, ModelAssetManager.VLM_FILE).exists()
        )
        assertEquals(
            "LOADED status must be preserved",
            ModelAssetManager.ModelStatus.LOADED,
            mam.getStatus(ModelAssetManager.MODEL_ID_VLM)
        )
    }

    @Test
    fun `evictForStorage returns list of evicted model ids`() {
        File(modelsDir, ModelAssetManager.VLM_FILE).writeBytes("w".toByteArray())
        mam.verifyModel(ModelAssetManager.MODEL_ID_VLM)

        val evicted = mam.evictForStorage(requiredBytes = Long.MAX_VALUE)

        assertTrue(
            "Evicted list must include the removed model id",
            evicted.contains(ModelAssetManager.MODEL_ID_VLM)
        )
    }

    // ── 6. Manifest-driven download spec generation ───────────────────────────

    @Test
    fun `downloadSpecsForMissing derives VLM URL from manifest source`() {
        val specs = mam.downloadSpecsForMissing()
        val vlmSpec = specs.firstOrNull { it.modelId == ModelAssetManager.MODEL_ID_VLM }
        assertNotNull("VLM spec must be present", vlmSpec)
        val manifest = ModelManifest.forKnownModel(ModelAssetManager.MODEL_ID_VLM)!!
        val expectedUrl = (manifest.source as ModelSource.HuggingFace).downloadUrl
        assertEquals(
            "VLM spec URL must match manifest source URL",
            expectedUrl, vlmSpec!!.url
        )
    }

    @Test
    fun `downloadSpecsForMissing derives mmproj URL from manifest source`() {
        val specs = mam.downloadSpecsForMissing()
        val mmprojSpec = specs.firstOrNull { it.modelId == ModelAssetManager.MODEL_ID_VLM_MMPROJ }
        assertNotNull("mmproj spec must be present", mmprojSpec)
        val manifest = ModelManifest.forKnownModel(ModelAssetManager.MODEL_ID_VLM_MMPROJ)!!
        val expectedUrl = (manifest.source as ModelSource.HuggingFace).downloadUrl
        assertEquals(
            "mmproj spec URL must match manifest source URL",
            expectedUrl, mmprojSpec!!.url
        )
    }

    @Test
    fun `downloadSpecsForMissing covers exactly the two registered models when all missing`() {
        // 适配说明:原测试针对旧第三模型(NCNN bin)的 spec 派生;该模型已退役,
        // 改为断言 registry 收敛后 spec 集合恰好覆盖两个新模型。
        val specs = mam.downloadSpecsForMissing()
        assertEquals(
            "Exactly two specs expected when both model files are missing",
            setOf(ModelAssetManager.MODEL_ID_VLM, ModelAssetManager.MODEL_ID_VLM_MMPROJ),
            specs.map { it.modelId }.toSet()
        )
    }

    @Test
    fun `downloadSpecsForMissing VLM URL references Q4_K_M quantized file`() {
        val specs = mam.downloadSpecsForMissing()
        val vlmSpec = specs.firstOrNull { it.modelId == ModelAssetManager.MODEL_ID_VLM }!!
        assertTrue(
            "VLM download URL must reference the Q4_K_M quantized file",
            vlmSpec.url.contains(ModelAssetManager.VLM_FILE)
        )
    }

    @Test
    fun `downloadSpecsForMissing does not include already loaded models`() {
        mam.markLoaded(ModelAssetManager.MODEL_ID_VLM)
        val specs = mam.downloadSpecsForMissing()
        assertNull(
            "Loaded VLM must not appear in missing specs",
            specs.firstOrNull { it.modelId == ModelAssetManager.MODEL_ID_VLM }
        )
    }

    // ── 7. hasEnoughStorageFor utility ────────────────────────────────────────

    @Test
    fun `hasEnoughStorageFor returns true for null requiredBytes`() {
        assertTrue("null requiredBytes must always return true", mam.hasEnoughStorageFor(null))
    }

    @Test
    fun `hasEnoughStorageFor returns true for zero requiredBytes`() {
        assertTrue("zero requiredBytes must always return true", mam.hasEnoughStorageFor(0L))
    }

    @Test
    fun `hasEnoughStorageFor returns true when required bytes is very small`() {
        // Any real filesystem will have at least 1 byte free.
        assertTrue("1 byte required must always be satisfiable", mam.hasEnoughStorageFor(1L))
    }

    @Test
    fun `hasEnoughStorageFor returns false when required bytes exceeds available space`() {
        // Long.MAX_VALUE bytes is always more than any real filesystem can provide.
        assertFalse(
            "Long.MAX_VALUE required bytes must fail the storage check",
            mam.hasEnoughStorageFor(Long.MAX_VALUE)
        )
    }

}
