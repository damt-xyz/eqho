//! The website shows one sentence before and after "Clean up speech", in every language it speaks.
//! It has to be what Eqho really does with that sentence.
#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::fs;
use std::path::Path;

use eqho_core::spoken::tidy_spoken_text;

#[test]
fn the_example_on_the_website_is_what_eqho_does() {
    let folder = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../../site/src/i18n");
    let Ok(files) = fs::read_dir(&folder) else { return }; // A source package without the website.
    let mut wrong = Vec::new();
    let mut seen = 0;
    for file in files.map(|f| f.unwrap().path()).filter(|p| p.extension().is_some_and(|e| e == "json")) {
        let tag = file.file_stem().unwrap().to_str().unwrap().to_owned();
        let texts: serde_json::Value = serde_json::from_str(&fs::read_to_string(&file).unwrap()).unwrap();
        let (Some(before), Some(after)) = (texts["clean.before"].as_str(), texts["clean.after"].as_str()) else {
            continue;
        };
        seen += 1;
        let written = tidy_spoken_text(before, tag.split('-').next().unwrap());
        if written != after {
            wrong.push(format!("{tag}: \"{before}\"\n  Eqho:    {written}\n  website: {after}"));
        }
    }
    assert!(seen > 0, "no example in {}", folder.display());
    assert!(wrong.is_empty(), "{}", wrong.join("\n"));
}
