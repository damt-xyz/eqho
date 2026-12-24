package xyz.damt.eqho.ime

import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.engine.FallbackEqhoEngine
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ImeHardeningTest {

    @Test
    fun testPrivacyPolicy_suppressesPasswordFields() {
        // Text password variations
        val textPw = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        val webPw = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val visiblePw = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(textPw, EditorInfo.IME_NULL))
        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(webPw, EditorInfo.IME_NULL))
        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(visiblePw, EditorInfo.IME_NULL))

        // Number password
        val numberPw = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(numberPw, EditorInfo.IME_NULL))
    }

    @Test
    fun testPrivacyPolicy_suppressesIncognitoAndSensitiveFields() {
        val normalText = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_NORMAL
        val incognitoFlag = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(normalText, incognitoFlag))
        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(0, incognitoFlag))

        val editorInfo = EditorInfo().apply {
            inputType = normalText
            imeOptions = incognitoFlag
        }
        assertTrue(ImePrivacyPolicy.shouldSuppressHistoryPersistence(editorInfo))
    }

    @Test
    fun testPrivacyPolicy_allowsNormalInputFields() {
        // Normal text
        val normalText = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_NORMAL
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(normalText, EditorInfo.IME_NULL))

        // Multi-line notes
        val multiLine = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(multiLine, EditorInfo.IME_NULL))

        // Email address
        val email = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(email, EditorInfo.IME_NULL))

        // Search / web edit text
        val search = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(search, EditorInfo.IME_NULL))

        // Null and zero types
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(0, 0))
        assertFalse(ImePrivacyPolicy.shouldSuppressHistoryPersistence(null))
    }

    @Test
    fun testDictationSessionController_resetUndoStateClearsState() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var deletedCount = 0

        val fakeSink = object : DictationTextSink {
            override fun commitText(text: String): Boolean = true
            override fun deleteLastCommitted(charCount: Int): Boolean {
                deletedCount = charCount
                return true
            }
            override fun copyToClipboard(text: String): Boolean = true
            override fun textBeforeCursor(): String = ""
        }

        val fakeAudioCapture = object : EqhoAudioCapture {
            override val isRecording: Boolean = false
            override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean = true
            override fun stop(): ShortArray = shortArrayOf(1, 2, 3)
            override fun cancel() = Unit
        }

        val fakeEngine = FallbackEqhoEngine()

        val controller = DictationSessionController(
            audioCapture = fakeAudioCapture,
            engine = fakeEngine,
            textSink = fakeSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                fakeEngine.initEngine(path, 4, false)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        testScheduler.advanceUntilIdle()

        controller.stopAndTranscribe()
        testScheduler.advanceUntilIdle()

        // Verify undo state is set after transcript commit
        assertTrue(controller.canUndo.first())
        assertTrue(controller.lastCommittedLength > 0)

        // Reset undo state (e.g. user switched input field or finished input)
        controller.resetUndoState()

        assertFalse(controller.canUndo.first())
        assertEquals(0, controller.lastCommittedLength)

        // Calling undoLastInsert should now return false and delete 0 chars
        val undoResult = controller.undoLastInsert()
        assertFalse(undoResult)
        assertEquals(0, deletedCount)
    }

    @Test
    fun testBackupRules_existAndExcludeSensitivePaths() {
        val baseDir = System.getProperty("user.dir") ?: "."
        val resXmlDir = File(baseDir, "src/main/res/xml")
        val altResXmlDir = File(baseDir, "mobile/android/app/src/main/res/xml")
        val xmlDir = if (resXmlDir.exists()) resXmlDir else altResXmlDir

        assertTrue("res/xml directory should exist at ${xmlDir.absolutePath}", xmlDir.exists())

        val dataExtractionRules = File(xmlDir, "data_extraction_rules.xml")
        assertTrue("data_extraction_rules.xml should exist", dataExtractionRules.exists())
        val dataExtractionContent = dataExtractionRules.readText()
        assertTrue(dataExtractionContent.contains("<data-extraction-rules>"))
        assertTrue(dataExtractionContent.contains("<cloud-backup>"))
        assertTrue(dataExtractionContent.contains("<device-transfer>"))
        assertTrue(dataExtractionContent.contains("history.jsonl"))
        assertTrue(dataExtractionContent.contains("models"))
        assertTrue(dataExtractionContent.contains("eqho_prefs.xml"))

        val backupRules = File(xmlDir, "backup_rules.xml")
        assertTrue("backup_rules.xml should exist", backupRules.exists())
        val backupContent = backupRules.readText()
        assertTrue(backupContent.contains("<full-backup-content>"))
        assertTrue(backupContent.contains("history.jsonl"))
        assertTrue(backupContent.contains("models"))
        assertTrue(backupContent.contains("eqho_prefs.xml"))
    }
}
