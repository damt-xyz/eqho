package xyz.damt.eqho.engine

/** One TinyASR language pack: a small model for one to six related languages. */
data class TinyPack(
    /** The pack's name at its makers, for example `pl-cs-sk`. */
    val name: String,
    /** The dictation languages Eqho offers with it. A pack may know more. */
    val languages: List<String>,
    val modelBytes: Long,
    val sha256: String
) {
    /** Model key in Eqho, also the name of its folder. */
    val key: String get() = TinyAsrCatalog.KEY_PREFIX + name
}

/**
 * The TinyASR packs (30 to 40 MB each). The files are the ones in `eqho-core/src/tinypacks.rs`, which
 * the desktop app downloads too; `TinyAsrCatalogTest` fails when the two lists differ.
 *
 * Which language gets which quality follows the measurements in `docs/ai/DECISIONS.md` (2026-12-25).
 */
object TinyAsrCatalog {
    const val KEY_PREFIX = "tinyasr-"

    /** Version of `TelegramMessenger/TinyASR` on Hugging Face that all packs come from. */
    const val REVISION = "7a22af6ecb5b28aab96afb92be6b528b079a4d7d"

    /** The speech detector that comes with every pack. */
    private const val VAD_FILE = "silero_vad.onnx.gz"
    private const val VAD_BYTES = 1_936_861L
    private const val VAD_SHA256 = "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"

    private const val BASE_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REVISION/models"
    private const val BYTES_PER_MB = 1024L * 1024L

    val PACKS: List<TinyPack> = listOf(
        TinyPack(
            name = "bg-sr-hr-bs-sl-mk",
            languages = listOf("bg", "sr", "hr", "bs", "sl", "mk"),
            modelBytes = 36_792_910L,
            sha256 = "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189"
        ),
        TinyPack(
            name = "en-es-it-pt",
            languages = listOf("es", "it", "pt"),
            modelBytes = 32_201_841L,
            sha256 = "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"
        ),
        TinyPack(
            name = "en-ru-uk",
            languages = listOf("ru", "uk"),
            modelBytes = 33_400_935L,
            sha256 = "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"
        ),
        TinyPack(
            name = "fa",
            languages = listOf("fa"),
            modelBytes = 35_815_690L,
            sha256 = "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f"
        ),
        TinyPack(
            name = "fr-de",
            languages = listOf("fr", "de"),
            modelBytes = 32_274_593L,
            sha256 = "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"
        ),
        TinyPack(
            name = "hi-mr-ur",
            languages = listOf("ur"),
            modelBytes = 31_845_582L,
            sha256 = "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed"
        ),
        TinyPack(
            name = "hu-fi-et",
            languages = listOf("hu", "fi", "et"),
            modelBytes = 37_774_766L,
            sha256 = "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353"
        ),
        TinyPack(
            name = "id-ms",
            languages = listOf("id"),
            modelBytes = 31_307_736L,
            sha256 = "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac"
        ),
        TinyPack(
            name = "ja",
            languages = listOf("ja"),
            modelBytes = 38_764_152L,
            sha256 = "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"
        ),
        TinyPack(
            name = "ko",
            languages = listOf("ko"),
            modelBytes = 37_771_646L,
            sha256 = "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0"
        ),
        TinyPack(
            name = "lt-lv",
            languages = listOf("lt", "lv"),
            modelBytes = 36_807_639L,
            sha256 = "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991"
        ),
        TinyPack(
            name = "nl-sv-no-da-is-af",
            languages = listOf("nl"),
            modelBytes = 38_278_216L,
            sha256 = "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234"
        ),
        TinyPack(
            name = "pl-cs-sk",
            languages = listOf("pl", "cs", "sk"),
            modelBytes = 31_813_763L,
            sha256 = "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd"
        ),
        TinyPack(
            name = "ro-sq",
            languages = listOf("ro", "sq"),
            modelBytes = 36_809_390L,
            sha256 = "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91"
        ),
        TinyPack(
            name = "th-lo",
            languages = listOf("th", "lo"),
            modelBytes = 36_804_870L,
            sha256 = "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8"
        ),
        TinyPack(
            name = "tr-az",
            languages = listOf("tr", "az"),
            modelBytes = 31_313_496L,
            sha256 = "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78"
        ),
        TinyPack(
            name = "vi",
            languages = listOf("vi"),
            modelBytes = 36_794_068L,
            sha256 = "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe"
        ),
        TinyPack(
            name = "zh",
            languages = listOf("zh"),
            modelBytes = 37_248_428L,
            sha256 = "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59"
        )
    )

    /**
     * Languages in which our recordings gave the pack no more mistakes than European Turbo, at a
     * twentieth of the size. Both are offered, the pack is the default (owner, 2026-12-25).
     */
    private val AS_GOOD_AS_TURBO = setOf("bg", "cs", "fi", "hr", "pl", "ro", "ru", "sk", "uk")

    fun isTinyModelKey(modelKey: String): Boolean = packForKey(modelKey) != null

    fun packForKey(modelKey: String): TinyPack? =
        PACKS.firstOrNull { it.key.equals(modelKey.trim(), ignoreCase = true) }

    fun packForLanguage(languageCode: String): TinyPack? {
        val code = languageCode.trim().lowercase()
        return PACKS.firstOrNull { code in it.languages }
    }

    /** True when a language should start with its TinyASR pack even on a phone that can run a big model. */
    fun isFirstChoice(languageCode: String): Boolean = languageCode.trim().lowercase() in AS_GOOD_AS_TURBO

    /**
     * The language to write a recording in. TinyASR has to be told, so "auto" becomes
     * [dictationLanguage] when the pack knows it.
     */
    fun languageFor(modelKey: String, requested: String, dictationLanguage: String): String {
        val pack = packForKey(modelKey) ?: return requested
        return listOf(requested, dictationLanguage).map { it.trim().lowercase() }.firstOrNull { it in pack.languages }
            ?: pack.languages.first()
    }

    /**
     * [modelKey], or the pack that knows [language] when [modelKey] is a pack that does not. Right after
     * a language was changed or its pack arrived, the active model can still be the old one, and a pack
     * hears nothing or nonsense in a language it was not made for.
     */
    fun keyForLanguage(modelKey: String, language: String): String {
        val pack = packForKey(modelKey) ?: return modelKey
        val code = language.trim().lowercase()
        return if (code in pack.languages) modelKey else packForLanguage(code)?.key ?: modelKey
    }

    /**
     * The model for recordings when none was chosen for them. They come in any language, which European
     * Turbo recognises by itself and a pack does not, so it goes before a pack when it is on the phone.
     */
    fun recordingModelKey(chosenKey: String, dictationKey: String, installedKeys: Collection<String>): String {
        val turbo = SherpaOnnxCatalog.PARAKEET_TDT_V3
        return when {
            chosenKey.isNotBlank() -> chosenKey
            isTinyModelKey(dictationKey) && turbo in installedKeys -> turbo
            else -> dictationKey
        }
    }

    fun modelSpecs(): List<MobileModelInfo> = PACKS.map { pack ->
        MobileModelInfo(
            key = pack.key,
            name = "TinyASR",
            // Rounded down like the download progress, so both show the same number.
            sizeMb = (pack.modelBytes + VAD_BYTES) / BYTES_PER_MB,
            ramRequirementMb = 2048,
            recommended = false,
            description = "Small and accurate.",
            ggmlFilename = "",
            onnxFiles = listOf(
                file("${pack.name}.tzf.gz", pack.modelBytes, pack.sha256),
                file(VAD_FILE, VAD_BYTES, VAD_SHA256)
            ),
            languages = pack.languages
        )
    }

    private fun file(name: String, bytes: Long, sha256: String) =
        ModelFileSpec(filename = name, bytes = bytes, sha256 = sha256, url = "$BASE_URL/$name")
}

/** Every model that is a folder with checked files: the sherpa-onnx ones and the TinyASR packs. */
object FolderModels {
    private val specs: List<MobileModelInfo> by lazy { SherpaOnnxCatalog.modelSpecs() + TinyAsrCatalog.modelSpecs() }

    fun modelSpecs(): List<MobileModelInfo> = specs

    fun specForKey(modelKey: String): MobileModelInfo? =
        specs.firstOrNull { it.key.equals(modelKey.trim(), ignoreCase = true) }

    /** Files of a model key, or null when the key is not a folder model. */
    fun filesForKey(modelKey: String): List<ModelFileSpec>? = specForKey(modelKey)?.onnxFiles

    fun isFolderModelKey(modelKey: String): Boolean = specForKey(modelKey) != null
}
