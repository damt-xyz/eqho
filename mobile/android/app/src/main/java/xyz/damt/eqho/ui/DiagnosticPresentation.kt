package xyz.damt.eqho.ui

private val technicalNames = listOf(
    "parakeet-tdt-v2" to "High quality", "parakeet-110m-en" to "Light",
    "parakeet-tdt-v3" to "High quality", "English Turbo" to "High quality",
    "European Turbo" to "High quality", "English Flash" to "Light",
    "Global Mini" to "Light", "small-q5" to "Light"
)
private val privatePath = Regex("/(?:data|storage|sdcard|mnt)/[^\\s,;)]*")
private val technicalName = Regex("(?i)\\b(?:lib)?(?:parakeet|moonshine|whisper|sherpa|tinyasr)[a-z0-9._-]*")
private val technicalFields = Regex("(?i)\\b(?:backend|provider|load_ms|infer_ms|rtf|rss_mb)\\s*[=:]\\s*[^\\s,;]+")
private val technicalTiming = Regex("(?i)\\b(?:load(?:ed in)?|infer(?:ence)?|decode)\\s*[=:]?\\s*\\d+(?:\\.\\d+)?\\s*(?:ms|seconds?|s)\\b")
private val technicalBackend = Regex("(?i)\\b(?:CPU|GPU|NNAPI|XNNPACK|Vulkan|CUDA)\\b")
private val repeatedSpace = Regex("\\s{2,}")

/** Presentation only: original diagnostic messages remain available in support reports. */
fun diagnosticPresentation(message: String): String {
    var result = privatePath.replace(message) { match ->
        val filename = match.value.substringAfterLast('/')
        if (filename.endsWith(".wav", true) || filename.endsWith(".mp3", true) ||
            filename.endsWith(".m4a", true) || filename.endsWith(".ogg", true)) filename else "private storage"
    }
    technicalNames.forEach { (technical, label) -> result = result.replace(technical, label, ignoreCase = true) }
    result = technicalName.replace(result, "speech recognition")
    result = technicalFields.replace(result, "")
    result = technicalTiming.replace(result, "")
    result = technicalBackend.replace(result, "")
    return repeatedSpace.replace(result, " ").trim(' ', '·', ',', ';')
}
