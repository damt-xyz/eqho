package xyz.damt.eqho.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.ModelFileSpec
import xyz.damt.eqho.engine.SherpaOnnxCatalog

/** The worker's trust checks: catalog equality and the parsed URL allow-list. */
class ModelFileSetValidatorTest {

    private val key: String = SherpaOnnxCatalog.modelSpecs().first { it.isOnnxModel }.key
    private val catalogFiles: List<ModelFileSpec> = SherpaOnnxCatalog.filesForKey(key)!!

    private fun trusted(url: String) = ModelFileSetValidator.isTrustedModelUrl(url)

    @Test
    fun catalogFilesPassUnchanged() {
        assertNull(ModelFileSetValidator.validate(key, catalogFiles))
        // Round trip through the WorkManager encoding stays equal.
        val decoded = SherpaModelFiles.decode(SherpaModelFiles.encode(catalogFiles))!!
        assertNull(ModelFileSetValidator.validate(key, decoded))
    }

    @Test
    fun unknownKeyIsRefused() {
        assertNotNull(ModelFileSetValidator.validate("no-such-model", catalogFiles))
    }

    @Test
    fun catalogMismatchesAreRefused() {
        val first = catalogFiles.first()
        fun mutated(f: ModelFileSpec) = listOf(f) + catalogFiles.drop(1)
        assertNotNull(ModelFileSetValidator.validate(key, mutated(first.copy(bytes = first.bytes + 1))))
        assertNotNull(ModelFileSetValidator.validate(key, mutated(first.copy(sha256 = "0".repeat(64)))))
        assertNotNull(ModelFileSetValidator.validate(key, mutated(first.copy(filename = "other.onnx"))))
        assertNotNull(ModelFileSetValidator.validate(key, mutated(first.copy(url = "https://huggingface.co/evil/x"))))
        assertNotNull(ModelFileSetValidator.validate(key, mutated(first.copy(fallbackUrls = emptyList()))))
        assertNotNull(ModelFileSetValidator.validate(key, catalogFiles.drop(1)))
        assertNotNull(ModelFileSetValidator.validate(key, emptyList()))
    }

    @Test
    fun badFallbackUrlIsRefused() {
        val first = catalogFiles.first()
        val files = listOf(first.copy(fallbackUrls = first.fallbackUrls + "https://evil.example/x")) + catalogFiles.drop(1)
        // Not equal to the catalog, and also untrusted on its own.
        assertNotNull(ModelFileSetValidator.validate(key, files))
        assertFalse(trusted("https://evil.example/x"))
    }

    @Test
    fun trustedUrlsAccepted() {
        assertTrue(trusted("https://github.com/damt-xyz/eqho-models/releases/download/v1/a.onnx"))
        assertTrue(trusted("https://huggingface.co/org/repo/resolve/abc/a.onnx"))
    }

    @Test
    fun untrustedUrlsRejected() {
        assertFalse("http", trusted("http://huggingface.co/org/repo/a.onnx"))
        assertFalse("http github", trusted("http://github.com/damt-xyz/eqho-models/a"))
        assertFalse("dotdot", trusted("https://github.com/damt-xyz/eqho-models/../evil/a"))
        assertFalse("encoded dotdot", trusted("https://github.com/damt-xyz/eqho-models/%2e%2e/evil/a"))
        assertFalse("hf dotdot", trusted("https://huggingface.co/a/../b"))
        assertFalse("other repo", trusted("https://github.com/someone/else/a"))
        assertFalse("prefix without slash", trusted("https://github.com/damt-xyz/eqho-models-evil/a"))
        assertFalse("lookalike github", trusted("https://github.com.evil.example/damt-xyz/eqho-models/a"))
        assertFalse("lookalike hf", trusted("https://huggingface.co.evil.example/a"))
        assertFalse("userinfo", trusted("https://huggingface.co@evil.example/a"))
        assertFalse("userinfo2", trusted("https://user:pw@huggingface.co/a"))
        assertFalse("port", trusted("https://huggingface.co:8443/a"))
        assertFalse("empty", trusted(""))
        assertFalse("garbage", trusted("not a url"))
        assertFalse("ftp", trusted("ftp://huggingface.co/a"))
    }

    @Test
    fun hostMatchIsExact() {
        assertEquals(false, trusted("https://evilgithub.com/damt-xyz/eqho-models/a"))
        assertEquals(false, trusted("https://sub.huggingface.co/a"))
    }
}
