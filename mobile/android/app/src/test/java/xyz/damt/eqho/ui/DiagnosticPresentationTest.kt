package xyz.damt.eqho.ui

import org.junit.Assert.*
import org.junit.Test

class DiagnosticPresentationTest {
    @Test fun ordinaryAudioErrorsAndLimitsStayUseful() {
        listOf("No speech detected.", "Microphone permission is not granted yet.", "Audio must be a minimum 2 seconds.", "File exceeds the 100 MB limit.")
            .forEach { assertEquals(it, diagnosticPresentation(it)) }
        assertEquals("Cannot decode meeting.wav", diagnosticPresentation("Cannot decode /storage/emulated/0/meeting.wav"))
    }
    @Test fun activityRetainsDistinctMeaningWithoutTechnicalIdentity() {
        val loaded = diagnosticPresentation("Loaded model=parakeet-tdt-v2 backend=CPU load_ms=34")
        val unloaded = diagnosticPresentation("Unloaded model=parakeet-tdt-v2")
        assertEquals("Loaded model=High quality", loaded)
        assertEquals("Unloaded model=High quality", unloaded)
        assertFalse(loaded.contains("parakeet"))
        assertFalse(loaded.contains("34"))
        assertEquals("Cannot load private storage", diagnosticPresentation("Cannot load /data/user/0/xyz.damt.eqho/files/models/onnx/parakeet-tdt-v2"))
    }
}
