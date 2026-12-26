//! The TinyASR language packs: file names, sizes, checksums and languages.
//!
//! This is the only list. The desktop app and Eqho Android both read it, so they always download the
//! same files. The engine that opens them is the crate `eqho-tiny`.
//!
//! One pack is one folder with two files, kept as they were downloaded (gzip): the model and the speech
//! detector. All packs were tested in this exact version. To move to a newer one, change
//! [`TINY_REVISION`], the GitHub commit in the macro and all checksums together.

use crate::modelstore::ModelFile;

/// Version of `TelegramMessenger/TinyASR` on Hugging Face that all packs come from.
pub const TINY_REVISION: &str = "7a22af6ecb5b28aab96afb92be6b528b079a4d7d";

/// One language pack: a small model for one to six related languages.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TinyPack {
    /// Model key in Eqho, also the name of its folder.
    pub key: &'static str,
    /// Languages it can write, as Eqho's language codes.
    pub languages: &'static [&'static str],
    /// Download size of both files together, in bytes.
    pub download_bytes: u64,
    /// The model and the speech detector.
    pub files: &'static [ModelFile],
}

macro_rules! tiny_file {
    ($name:expr, $bytes:expr, $sha256:expr, $fallback_sha256:expr) => {
        ModelFile {
            filename: $name,
            download_url: concat!(
                "https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/",
                $name
            ),
            fallback_url: concat!(
                "https://raw.githubusercontent.com/dkaraush/tinyasr/39021c5372df3d311c9968583c60331e03ab097b/models/",
                $name
            ),
            sha256: $sha256,
            fallback_sha256: $fallback_sha256,
            size_mb: ($bytes as u64).div_ceil(1024 * 1024),
            min_bytes: TINY_MIN_BYTES,
        }
    };
}

/// A file smaller than this is an error page or a broken download.
const TINY_MIN_BYTES: u64 = 1_000_000;
const VAD_BYTES: u64 = 1_936_861;

/// Name, languages, size in bytes, SHA-256 on Hugging Face, SHA-256 on GitHub (the same model, but some
/// files were packed again there).
macro_rules! tiny_pack {
    ($name:literal, [$($lang:literal),+], $bytes:literal, $sha256:literal, $github_sha256:literal) => {
        TinyPack {
            key: concat!("tinyasr-", $name),
            languages: &[$($lang),+],
            download_bytes: $bytes + VAD_BYTES,
            files: &[
                tiny_file!(concat!($name, ".tzf.gz"), $bytes, $sha256, $github_sha256),
                tiny_file!(
                    "silero_vad.onnx.gz",
                    VAD_BYTES,
                    "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
                    ""
                ),
            ],
        }
    };
}

pub const TINY_PACKS: &[TinyPack] = &[
    tiny_pack!(
        "ar",
        ["ar"],
        31_288_180,
        "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3",
        "5fe1ead077de58c3ad899b9ca8f25bf64797872ca8f8a380d41a8ed927e8cbb4"
    ),
    tiny_pack!(
        "bg-sr-hr-bs-sl-mk",
        ["bg", "sr", "hr", "bs", "sl", "mk"],
        36_792_910,
        "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189",
        "633afa5ce0d5f8395bf340c40d74135e8c688e9039d7a29b2f3793ceb1fe55a9"
    ),
    tiny_pack!(
        "el",
        ["el"],
        35_845_004,
        "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361",
        "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361"
    ),
    tiny_pack!(
        "en-es-it-pt",
        ["en", "es", "it", "pt"],
        32_201_841,
        "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
        "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"
    ),
    tiny_pack!(
        "en-ru-uk",
        ["en", "ru", "uk"],
        33_400_935,
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"
    ),
    tiny_pack!(
        "fa",
        ["fa"],
        35_815_690,
        "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f",
        "aaec798b1752cac92070a21f76ade1eb5773d118990345006f92891978a81514"
    ),
    tiny_pack!(
        "fr-de",
        ["fr", "de"],
        32_274_593,
        "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226",
        "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"
    ),
    tiny_pack!(
        "he",
        ["he"],
        37_799_563,
        "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365",
        "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365"
    ),
    tiny_pack!(
        "hi-mr-ur",
        ["hi", "mr", "ur"],
        31_845_582,
        "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed",
        "5f537351717b1770462a9d5b5c073e02a8f861b7610afcf517f7b7127cff3840"
    ),
    tiny_pack!(
        "hu-fi-et",
        ["hu", "fi", "et"],
        37_774_766,
        "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353",
        "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353"
    ),
    tiny_pack!(
        "id-ms",
        ["id", "ms"],
        31_307_736,
        "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac",
        "6182c427226c7ac59e92690fb86cde8414eba8ecb41af1d048bfb19d0e552756"
    ),
    tiny_pack!(
        "ja",
        ["ja"],
        38_764_152,
        "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7",
        "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"
    ),
    tiny_pack!(
        "ko",
        ["ko"],
        37_771_646,
        "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0",
        "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0"
    ),
    tiny_pack!(
        "lt-lv",
        ["lt", "lv"],
        36_807_639,
        "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991",
        "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991"
    ),
    // It knows Swedish and Danish too, but with 15.3 and 15.2 wrong words in 100. The limit is 14.
    tiny_pack!(
        "nl-sv-no-da-is-af",
        ["nl", "no", "is", "af"],
        38_278_216,
        "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234",
        "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234"
    ),
    tiny_pack!(
        "pl-cs-sk",
        ["pl", "cs", "sk"],
        31_813_763,
        "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd",
        "571550b959e5214de3d8426db75cf108eda63bb532795200c32f0838fbb91849"
    ),
    tiny_pack!(
        "ro-sq",
        ["ro", "sq"],
        36_809_390,
        "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91",
        "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91"
    ),
    tiny_pack!(
        "th-lo",
        ["th", "lo"],
        36_804_870,
        "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8",
        "eb8454822468b5d6b84846cd51ad92b1714278d435cefb818f8b43de68916e5c"
    ),
    tiny_pack!(
        "tr-az",
        ["tr", "az"],
        31_313_496,
        "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78",
        "84120b4649fa4d0d44888ef149d03cac9e4cdfd895d3dd17739f07cc63c85f67"
    ),
    tiny_pack!(
        "vi",
        ["vi"],
        36_794_068,
        "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe",
        "3181dd5e2382c447fb09e204b90dd43f5cf93d44dab32ee20bb2b162cee139bb"
    ),
    tiny_pack!(
        "zh",
        ["zh"],
        37_248_428,
        "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59",
        "5c381dab6ed388ac485c957835e3fe0d67edaebf00c98163b0666dabab478eea"
    ),
];

/// The pack whose Eqho key is `key`.
#[must_use]
pub const fn tiny_pack(key: &str) -> Option<&'static TinyPack> {
    let mut i = 0;
    while i < TINY_PACKS.len() {
        if same_text(TINY_PACKS[i].key, key) {
            return Some(&TINY_PACKS[i]);
        }
        i += 1;
    }
    None
}

/// `a == b`, also while the program is being built.
const fn same_text(a: &str, b: &str) -> bool {
    let (a, b) = (a.as_bytes(), b.as_bytes());
    if a.len() != b.len() {
        return false;
    }
    let mut i = 0;
    while i < a.len() {
        if a[i] != b[i] {
            return false;
        }
        i += 1;
    }
    true
}

/// The pack that can write `lang`. English is in two packs; the one with Spanish, Italian and
/// Portuguese comes first.
#[must_use]
pub fn tiny_pack_for_language(lang: &str) -> Option<&'static TinyPack> {
    let code = lang.trim();
    TINY_PACKS
        .iter()
        .find(|p| p.languages.iter().any(|l| l.eq_ignore_ascii_case(code)))
}

/// `true` when `key` is a language pack that cannot write `lang`: this happens after a switch to a
/// language whose own model is not downloaded yet.
#[must_use]
pub fn is_wrong_pack(key: &str, lang: &str) -> bool {
    tiny_pack(key).is_some_and(|p| {
        !p.languages
            .iter()
            .any(|l| l.eq_ignore_ascii_case(lang.trim()))
    })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use std::collections::BTreeSet;

    use super::*;

    #[test]
    fn every_pack_has_two_checked_files_from_the_fixed_version() {
        let mut keys = BTreeSet::new();
        for pack in TINY_PACKS {
            assert!(keys.insert(pack.key), "{} is listed twice", pack.key);
            assert!(!pack.languages.is_empty());
            assert_eq!(pack.files.len(), 2);
            assert!(pack.files[0].filename.ends_with(".tzf.gz"));
            assert_eq!(pack.files[1].filename, "silero_vad.onnx.gz");
            for file in pack.files {
                assert!(file.download_url.contains(TINY_REVISION), "{}", file.download_url);
                assert!(file.download_url.ends_with(file.filename));
                assert!(file.fallback_url.ends_with(file.filename));
                for sha in [file.sha256, file.fallback_sha256] {
                    assert!(sha.is_empty() || sha.len() == 64);
                    assert!(sha.chars().all(|c| c.is_ascii_digit() || ('a'..='f').contains(&c)));
                }
                assert_eq!(file.sha256.len(), 64);
            }
            // A pack is small: that is the point of it.
            assert!((30_000_000..45_000_000).contains(&pack.download_bytes), "{}", pack.key);
        }
    }

    #[test]
    fn packs_are_found_by_language_and_by_key() {
        for (lang, key) in [
            ("mk", "tinyasr-bg-sr-hr-bs-sl-mk"),
            (" SK ", "tinyasr-pl-cs-sk"),
            ("en", "tinyasr-en-es-it-pt"),
            ("uk", "tinyasr-en-ru-uk"),
            ("lv", "tinyasr-lt-lv"),
        ] {
            assert_eq!(tiny_pack_for_language(lang).unwrap().key, key);
            assert!(tiny_pack(key).is_some());
        }
        assert_eq!(tiny_pack_for_language("xx"), None);
        assert_eq!(tiny_pack("small-q5"), None);
        assert!(is_wrong_pack("tinyasr-pl-cs-sk", "hr"));
        assert!(!is_wrong_pack("tinyasr-pl-cs-sk", "cs"));
        assert!(!is_wrong_pack("small-q5", "hr"));
    }

    /// Every language Eqho offers has a pack, except the two where it makes too many mistakes.
    #[test]
    fn eqho_languages_have_a_pack_when_it_is_good_enough() {
        for lang in crate::settings::LANGUAGE_TIERS {
            let too_weak = ["sv", "da"].contains(&lang.code);
            assert_eq!(tiny_pack_for_language(lang.code).is_none(), too_weak, "{}", lang.name);
        }
    }
}
