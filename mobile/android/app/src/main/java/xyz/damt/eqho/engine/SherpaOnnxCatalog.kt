package xyz.damt.eqho.engine

/**
 * Offline sherpa-onnx speech models offered NEXT TO the existing Whisper ggml models.
 * The curated mobile catalog (`curateVerifiedMobileModels`) assigns the `recommended`
 * flag; English Flash is the default when no dictation language is chosen.
 */
object SherpaOnnxCatalog {

    const val PARAKEET_110M_EN = "parakeet-110m-en"
    const val PARAKEET_TDT_V2 = "parakeet-tdt-v2"
    const val PARAKEET_TDT_V3 = "parakeet-tdt-v3"

    const val SHERPA_ONNX_VERSION = "2.0.4"

    /**
     * The 16 languages the Play build offers on Parakeet TDT v3: English and 15 European ones
     * (cs, hr and ro passed the accuracy line on 200 clean recordings each).
     */
    val PARAKEET_V3_LANGUAGES: List<String> = listOf(
        "en", "de", "it", "es", "pt", "ru", "nl", "pl", "fr", "uk", "bg", "sk", "fi",
        "cs", "hr", "ro"
    )

    val SHERPA_MODEL_KEYS: Set<String> = setOf(
        PARAKEET_110M_EN,
        PARAKEET_TDT_V2,
        PARAKEET_TDT_V3
    )

    /**
     * Both English models leave out sentences when several people speak in one long piece. They get
     * pieces of 4 to 8 seconds from recordings; the other models do better with long ones.
     */
    fun needsShortPieces(modelKey: String): Boolean =
        modelKey == PARAKEET_110M_EN || modelKey == PARAKEET_TDT_V2

    fun isSherpaModelKey(modelKey: String): Boolean =
        modelKey.trim().lowercase() in SHERPA_MODEL_KEYS

    @Volatile
    private var nativeLibraryPackaged: Boolean? = null

    /**
     * True when the sherpa-onnx JNI library is actually packaged and loadable in this build.
     * Normal builds, F-Droid's included, package `libsherpa-onnx-jni.so` + `libonnxruntime.so`.
     * Builds with `build-native.sh --no-sherpa` do not, and the sherpa models are hidden
     * from every model list. Probing `System.loadLibrary` is idempotent — the engine loads
     * the same library again when a sherpa model actually starts.
     */
    fun isNativeLibraryPackaged(): Boolean {
        nativeLibraryPackaged?.let { return it }
        val packaged = runCatching { System.loadLibrary("sherpa-onnx-jni") }.isSuccess
        nativeLibraryPackaged = packaged
        return packaged
    }

    // Primary host: our own GitHub releases (github.com/damt-xyz/eqho-models). Every file
    // was verified byte-identical (size + SHA-256) to the pins below before upload.
    // Fallback host: Hugging Face, pinned to the exact upstream commits (`sha`) so a
    // repo-side file swap can never silently break the SHA-256-verified file sets below.
    // The SHA-256 check is mandatory and identical on both hosts.
    private const val GITHUB_RELEASES_BASE_URL =
        "https://github.com/damt-xyz/eqho-models/releases/download"
    private const val PARAKEET_110M_EN_TAG = "english-flash-v1"
    private const val PARAKEET_TDT_V2_TAG = "english-turbo-v1"
    private const val PARAKEET_TDT_V3_TAG = "european-turbo-v1"
    private const val PARAKEET_110M_EN_HF_URL =
        "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d"
    private const val PARAKEET_TDT_V2_HF_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114"
    private const val PARAKEET_TDT_V3_HF_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0"

    /**
     * The three sherpa-onnx models, sized to the sum of their verified file sets.
     * None of them carries `recommended = true` here; the curated catalog
     * (`curateVerifiedMobileModels`) assigns that flag for the current default model.
     */
    fun modelSpecs(): List<MobileModelInfo> = listOf(
        MobileModelInfo(
            key = PARAKEET_110M_EN,
            name = "English Flash",
            sizeMb = 130,
            ramRequirementMb = 2048,
            recommended = false,
            description = "Very fast English with punctuation.",
            ggmlFilename = "",
            englishOnly = true,
            onnxFiles = listOf(
                ModelFileSpec(
                    filename = "encoder.int8.onnx",
                    bytes = 131113202L,
                    sha256 = "0f35509ddeb9b39002fb077d979a9fe74f06eb0bc4dd5c34f512f82e5111d657",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_110M_EN_TAG/encoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_110M_EN_HF_URL/encoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "decoder.int8.onnx",
                    bytes = 3955863L,
                    sha256 = "f7c331c5504c2e593c76ed22b728e3f554af6c4a383dde862e719ced08b1da19",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_110M_EN_TAG/decoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_110M_EN_HF_URL/decoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "joiner.int8.onnx",
                    bytes = 1411403L,
                    sha256 = "bf7dff69e9f2cdbe9943d70da358f38b361c115ba0105bae7e908e0d6ec782f6",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_110M_EN_TAG/joiner.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_110M_EN_HF_URL/joiner.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "tokens.txt",
                    bytes = 9953L,
                    sha256 = "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_110M_EN_TAG/tokens.txt",
                    fallbackUrls = listOf("$PARAKEET_110M_EN_HF_URL/tokens.txt")
                )
            )
        ),
        MobileModelInfo(
            key = PARAKEET_TDT_V2,
            name = "English Turbo",
            sizeMb = 631,
            ramRequirementMb = 6144,
            recommended = false,
            description = "Top English accuracy.",
            ggmlFilename = "",
            englishOnly = true,
            onnxFiles = listOf(
                ModelFileSpec(
                    filename = "encoder.int8.onnx",
                    bytes = 652282309L,
                    sha256 = "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V2_TAG/encoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V2_HF_URL/encoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "decoder.int8.onnx",
                    bytes = 7257753L,
                    sha256 = "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V2_TAG/decoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V2_HF_URL/decoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "joiner.int8.onnx",
                    bytes = 1739080L,
                    sha256 = "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V2_TAG/joiner.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V2_HF_URL/joiner.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "tokens.txt",
                    bytes = 9384L,
                    sha256 = "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V2_TAG/tokens.txt",
                    fallbackUrls = listOf("$PARAKEET_TDT_V2_HF_URL/tokens.txt")
                )
            )
        ),
        MobileModelInfo(
            key = PARAKEET_TDT_V3,
            name = "European Turbo",
            sizeMb = 640,
            ramRequirementMb = 6144,
            recommended = false,
            description = "Fast, accurate dictation for European languages.",
            ggmlFilename = "",
            englishOnly = false,
            languages = PARAKEET_V3_LANGUAGES,
            onnxFiles = listOf(
                ModelFileSpec(
                    filename = "encoder.int8.onnx",
                    bytes = 653312901L,
                    sha256 = "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V3_TAG/encoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V3_HF_URL/encoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "decoder.int8.onnx",
                    bytes = 11845274L,
                    sha256 = "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V3_TAG/decoder.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V3_HF_URL/decoder.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "joiner.int8.onnx",
                    bytes = 6355277L,
                    sha256 = "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V3_TAG/joiner.int8.onnx",
                    fallbackUrls = listOf("$PARAKEET_TDT_V3_HF_URL/joiner.int8.onnx")
                ),
                ModelFileSpec(
                    filename = "tokens.txt",
                    bytes = 93939L,
                    sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
                    url = "$GITHUB_RELEASES_BASE_URL/$PARAKEET_TDT_V3_TAG/tokens.txt",
                    fallbackUrls = listOf("$PARAKEET_TDT_V3_HF_URL/tokens.txt")
                )
            )
        )
    )

    fun specForKey(modelKey: String): MobileModelInfo? =
        modelSpecs().firstOrNull { it.key.equals(modelKey.trim(), ignoreCase = true) }

    /** Files of a model key, or null when the key is not a sherpa model. */
    fun filesForKey(modelKey: String): List<ModelFileSpec>? =
        specForKey(modelKey)?.onnxFiles
}
