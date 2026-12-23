package xyz.damt.eqho.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.io.File

class LanguageLockTest {
    private val v3 = SherpaOnnxCatalog.PARAKEET_TDT_V3

    @Test
    fun everyLanguageTheModelIsOfferedForHasALock() {
        val offered = listOf(
            "en", "de", "it", "es", "pt", "ru", "nl", "pl", "fr", "uk", "bg", "sk", "fi", "cs", "hr", "ro"
        )
        assertEquals(offered, offered.map { LanguageLock.languageFor(v3, it) })
        assertEquals("hr", LanguageLock.languageFor(v3, " HR "))
        assertNull(LanguageLock.languageFor(v3, "auto"))
        assertNull(LanguageLock.languageFor(SherpaOnnxCatalog.PARAKEET_110M_EN, "en"))
    }

    @Test
    fun onlyLettersOfTheLanguageAreAllowed() {
        for (piece in listOf("▁Čaša", "đ", "ž", "▁WhatsApp", "7", ",", "€", "▁")) {
            assertTrue(piece, LanguageLock.isAllowed(piece, "hr"))
        }
        for (piece in listOf("▁това", "ы", "ł", "ñ", "ü")) assertFalse(piece, LanguageLock.isAllowed(piece, "hr"))
        for (piece in listOf("▁това", "▁Google")) assertTrue(piece, LanguageLock.isAllowed(piece, "bg"))
        assertFalse(LanguageLock.isAllowed("ы", "bg"))
        assertFalse(LanguageLock.isAllowed("č", "bg"))
    }

    @Test
    fun penaltiesFollowTheNumbersOfThePiecesAndSpareControlPieces() {
        val tokens = listOf("<unk> 0", "▁da 1", "▁това 2", "<|bg|> 3", "š 4", "ы 5", "<blk> 6", "")
        assertArrayEquals(
            floatArrayOf(0f, 0f, -10_000f, 0f, 0f, -10_000f, 0f),
            LanguageLock.penalties(tokens, "hr"),
            0f
        )
    }

    /** The parts of the real joiner file that the lock looks for. */
    private fun joiner(scores: Int = 300, lastSteps: Int = 1): ByteArray {
        val node = byteArrayOf(0x0A, 0x01, 'x'.code.toByte(), 0x12, 0x07) + "outputs".toByteArray()
        val size = byteArrayOf(0x08, ((scores and 0x7F) or 0x80).toByte(), (scores shr 7).toByte())
        val output = byteArrayOf(0x0A, 0x07) + "outputs".toByteArray() +
            byteArrayOf(0x12, 0x10) + "Addoutputs_dim_2".toByteArray() + byteArrayOf(0x0A, size.size.toByte()) + size
        return ByteArray(40) { 9 } + (1..lastSteps).fold(ByteArray(0)) { all, _ -> all + node } + output
    }

    @Test
    fun theLockIsAddedAfterTheScoresAndNothingElseChanges() {
        val original = joiner()
        val locked = LanguageLock.addLock(original, floatArrayOf(0f, -10_000f))!!
        val renamed = String(original, Charsets.ISO_8859_1).replaceFirst("\u0012\u0007outputs", "\u0012\u0007outputz")
        assertEquals(renamed, String(locked.copyOf(original.size), Charsets.ISO_8859_1))

        val added = locked.copyOfRange(original.size, locked.size)
        val text = String(added, Charsets.ISO_8859_1)
        assertTrue(text.contains("\u000A\u0007outputz\u000A\u000Dlanguage_lock\u0012\u0007outputs\u0022\u0003Add"))
        val values = ByteBuffer.wrap(added, added.size - 300 * 4, 300 * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        assertEquals(listOf(0f, -10_000f, 0f), listOf(values[0], values[1], values[2]))
        assertEquals(0f, values[299], 0f)
    }

    @Test
    fun anUnfamiliarFileIsLeftAlone() {
        assertNull(LanguageLock.addLock(ByteArray(500), FloatArray(3)))
        assertNull(LanguageLock.addLock(joiner(lastSteps = 2), FloatArray(3)))
        assertNull("more pieces than scores", LanguageLock.addLock(joiner(), FloatArray(301)))
    }

    @Test
    fun oneLockedFileIsKeptNextToTheModel() {
        val dir = Files.createTempDirectory("lock-test-").toFile()
        val original = File(dir, "joiner.int8.onnx").apply { writeBytes(joiner()) }
        val tokens = File(dir, "tokens.txt").apply { writeText("<unk> 0\n▁това 1\n") }
        val croatian = LanguageLock.lockedJoiner(dir, original, tokens, "hr")!!
        assertTrue(croatian.isFile)
        val bulgarian = LanguageLock.lockedJoiner(dir, original, tokens, "bg")!!
        assertTrue(bulgarian.isFile)
        assertFalse("the one before is removed", croatian.exists())
        assertArrayEquals(joiner(), original.readBytes())

        original.writeBytes(ByteArray(10))
        assertNull(LanguageLock.lockedJoiner(dir, original, tokens, "hr"))
        assertEquals(setOf("joiner.int8.onnx", "tokens.txt"), dir.list()!!.toSet())
    }
}
