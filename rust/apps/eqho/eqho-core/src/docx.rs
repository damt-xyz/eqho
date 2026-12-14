//! Zero-dependency pure-Rust document export (`.docx`, `.md`, `.txt`, `.rtf`) for 1-click
//! "Send to Word" and custom writer/reader apps from Eqho History.

use std::fs;
use std::path::{Path, PathBuf};

use jiff::Timestamp;
use jiff::tz::TimeZone;

/// Supported document export formats for History entries.
pub const EXPORT_FORMATS: [&str; 4] = ["docx", "md", "txt", "rtf"];

/// Normalize a user or settings document format string to one of [`EXPORT_FORMATS`].
#[must_use]
pub fn normalize_export_format(raw: &str) -> &'static str {
    match raw.trim().trim_start_matches('.').to_ascii_lowercase().as_str() {
        "md" | "markdown" => "md",
        "txt" | "text" => "txt",
        "rtf" => "rtf",
        _ => "docx",
    }
}

/// Human-friendly label for a document export format.
#[must_use]
pub fn export_format_label(format: &str) -> &'static str {
    match normalize_export_format(format) {
        "md" => "Markdown (.md)",
        "txt" => "Plain Text (.txt)",
        "rtf" => "Rich Text (.rtf)",
        _ => "Word (.docx)",
    }
}

/// Short display name when exporting using the OS default app for a format.
#[must_use]
pub fn default_target_name_for_format(format: &str) -> &'static str {
    match normalize_export_format(format) {
        "md" => "Markdown",
        "txt" => "Text",
        "rtf" => "Rich Text",
        _ => "Word",
    }
}

/// Compact file-extension badge shown on small quick-format export buttons (`.md`, `.txt`, `.rtf`, `.docx`).
#[must_use]
pub fn short_format_badge(format: &str) -> &'static str {
    match normalize_export_format(format) {
        "md" => ".md",
        "txt" => ".txt",
        "rtf" => ".rtf",
        _ => ".docx",
    }
}

fn app_stem_raw(path: &Path) -> String {
    let full = path.to_string_lossy();
    let tail = full
        .trim()
        .trim_end_matches(['/', '\\'])
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or("");
    tail.strip_suffix(".exe")
        .or_else(|| tail.strip_suffix(".EXE"))
        .or_else(|| tail.strip_suffix(".app"))
        .or_else(|| tail.strip_suffix(".APP"))
        .or_else(|| tail.strip_suffix(".lnk"))
        .or_else(|| tail.strip_suffix(".LNK"))
        .or_else(|| tail.strip_suffix(".bat"))
        .or_else(|| tail.strip_suffix(".cmd"))
        .unwrap_or(tail)
        .trim()
        .to_owned()
}

/// Choose a safe export format for `path`, automatically switching plain-text, code, and
/// Markdown editors away from binary `.docx` ZIP archives so they open readable text cleanly.
#[must_use]
pub fn recommended_format_for_app(path: &Path, requested_format: &str) -> &'static str {
    let norm = normalize_export_format(requested_format);
    if norm != "docx" {
        return norm;
    }
    match app_stem_raw(path).to_ascii_lowercase().as_str() {
        "notepad++" | "notepad" | "notepad2" | "notepad3" | "notepad4" | "code"
        | "code - insiders" | "cursor" | "windsurf" | "subl" | "sublime_text" | "gedit"
        | "kate" | "kwrite" | "mousepad" | "xed" | "pluma" | "leafpad" | "featherpad"
        | "vim" | "gvim" | "nvim" | "emacs" | "nano" | "textmate" | "bbedit" | "nova"
        | "zed" | "atom" | "brackets" | "geany" | "scite" | "ultraedit" | "editplus"
        | "emeditor" | "textpad" | "pspad" | "akelpad" => "txt",
        "obsidian" | "typora" | "marktext" | "logseq" | "zettlr" | "joplin" | "bear"
        | "ia writer" | "iawriter" | "ulysses" | "apostrophe" | "ghostwriter" | "qownnotes" => {
            "md"
        }
        _ => norm,
    }
}

/// Derive a clean human-readable app name from a picked writer/reader executable path.
#[must_use]
pub fn friendly_app_name_from_path(path: &Path) -> String {
    let raw = app_stem_raw(path);
    if raw.is_empty() {
        return "App".to_owned();
    }
    match raw.to_ascii_lowercase().as_str() {
        "winword" => "Word".to_owned(),
        "swriter" => "LibreOffice Writer".to_owned(),
        "soffice" => "LibreOffice".to_owned(),
        "notepad++" => "Notepad++".to_owned(),
        "notepad" => "Notepad".to_owned(),
        "wordpad" => "WordPad".to_owned(),
        "code" | "code - insiders" => "VS Code".to_owned(),
        "cursor" => "Cursor".to_owned(),
        "obsidian" => "Obsidian".to_owned(),
        "notion" => "Notion".to_owned(),
        "typora" => "Typora".to_owned(),
        "scrivener" => "Scrivener".to_owned(),
        "pages" => "Pages".to_owned(),
        "textedit" => "TextEdit".to_owned(),
        "gedit" => "Text Editor".to_owned(),
        "kate" => "Kate".to_owned(),
        "subl" | "sublime_text" => "Sublime Text".to_owned(),
        "calibre" | "ebook-viewer" => "Calibre".to_owned(),
        "marktext" => "MarkText".to_owned(),
        "logseq" => "Logseq".to_owned(),
        "zettlr" => "Zettlr".to_owned(),
        _ => {
            let mut chars = raw.chars();
            match chars.next() {
                Some(first) => format!("{}{}", first.to_uppercase(), chars.as_str()),
                None => "App".to_owned(),
            }
        }
    }
}

/// Split transcript text into clean readable paragraphs.
///
/// Preserves explicit newlines, and breaks long single-block audio transcripts (> 550 chars)
/// into readable ~4-sentence paragraphs so exported Word / Markdown / RTF docs read cleanly.
#[must_use]
pub fn split_into_paragraphs(text: &str) -> Vec<String> {
    const AUTO_PARA_TARGET_CHARS: usize = 550;
    const AUTO_PARA_MAX_SENTENCES: usize = 4;

    let mut out = Vec::new();
    for raw_line in text.replace("\r\n", "\n").split('\n') {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if line.chars().count() <= AUTO_PARA_TARGET_CHARS {
            out.push(line.to_owned());
            continue;
        }

        // Split long walls of text on sentence endings every ~4 sentences or ~550 chars.
        let mut current = String::new();
        let mut sentence_count = 0usize;
        let mut start = 0usize;
        let chars: Vec<(usize, char)> = line.char_indices().collect();

        for (i, &(byte_idx, ch)) in chars.iter().enumerate() {
            let end_byte = byte_idx + ch.len_utf8();
            let is_cjk_end = matches!(ch, '。' | '！' | '？');
            let is_punct_end = matches!(ch, '.' | '!' | '?')
                && chars
                    .get(i + 1)
                    .is_none_or(|&(_, next)| next.is_whitespace());
            let is_last = i + 1 == chars.len();
            if is_cjk_end || is_punct_end || is_last {
                let seg = line[start..end_byte].trim();
                if !seg.is_empty() {
                    if !current.is_empty() {
                        current.push(' ');
                    }
                    current.push_str(seg);
                    sentence_count += 1;
                }
                start = end_byte;
                if !is_last
                    && (sentence_count >= AUTO_PARA_MAX_SENTENCES
                        || current.chars().count() >= AUTO_PARA_TARGET_CHARS)
                {
                    out.push(std::mem::take(&mut current));
                    sentence_count = 0;
                }
            }
        }
        if !current.is_empty() {
            out.push(current);
        }
    }
    out
}

/// Write a formatted transcript document (`.docx`, `.md`, `.txt`, or `.rtf`) to `export_dir`
/// and return the created file path.
pub fn write_transcript_document(
    export_dir: &Path,
    format: &str,
    title: &str,
    meta: &str,
    body: &str,
) -> Result<PathBuf, std::io::Error> {
    let ext = normalize_export_format(format);
    fs::create_dir_all(export_dir)?;

    let stamp = Timestamp::now()
        .to_zoned_datetime(TimeZone::system())
        .strftime("%Y-%m-%d_%H-%M-%S")
        .to_string();
    let mut dest = export_dir.join(format!("eqho-transcript-{stamp}.{ext}"));
    let mut suffix = 2u32;
    while dest.exists() {
        dest = export_dir.join(format!("eqho-transcript-{stamp}-{suffix}.{ext}"));
        suffix = suffix.saturating_add(1);
    }

    let bytes = match ext {
        "md" => build_markdown(title, meta, body).into_bytes(),
        "txt" => build_plain_text(title, meta, body).into_bytes(),
        "rtf" => build_rtf(title, meta, body).into_bytes(),
        _ => build_docx_bytes(title, meta, body),
    };
    fs::write(&dest, bytes)?;
    Ok(dest)
}

/// Build a clean Markdown document string.
#[must_use]
pub fn build_markdown(title: &str, meta: &str, body: &str) -> String {
    let mut out = String::new();
    let t = title.trim();
    if !t.is_empty() {
        out.push_str("# ");
        out.push_str(t);
        out.push_str("\n\n");
    }
    let m = meta.trim();
    if !m.is_empty() {
        out.push('*');
        out.push_str(m);
        out.push_str("*\n\n");
    }
    let paras = split_into_paragraphs(body);
    out.push_str(&paras.join("\n\n"));
    out.push('\n');
    out
}

/// Build a clean plain-text document string.
#[must_use]
pub fn build_plain_text(title: &str, meta: &str, body: &str) -> String {
    let mut out = String::new();
    let t = title.trim();
    let m = meta.trim();
    if !t.is_empty() {
        out.push_str(t);
        out.push('\n');
    }
    if !m.is_empty() {
        out.push_str(m);
        out.push('\n');
    }
    if !out.is_empty() {
        out.push('\n');
    }
    let paras = split_into_paragraphs(body);
    out.push_str(&paras.join("\n\n"));
    out.push('\n');
    out
}

/// Build a valid Rich Text Format (`.rtf`) document with full Unicode escaping.
#[must_use]
pub fn build_rtf(title: &str, meta: &str, body: &str) -> String {
    let mut out = String::from(
        "{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc1\
         {\\fonttbl{\\f0\\fswiss Segoe UI;}}\
         {\\colortbl;\\red17\\green24\\blue39;\\red107\\green114\\blue128;\\red31\\green41\\blue55;}\
         \\f0\\fs22\\sl276\\slmult1\n",
    );
    let t = title.trim();
    if !t.is_empty() {
        out.push_str("\\pard\\sa100\\b\\fs32\\cf1 ");
        push_rtf_escaped(&mut out, t);
        out.push_str("\\b0\\par\n");
    }
    let m = meta.trim();
    if !m.is_empty() {
        out.push_str("\\pard\\sa200\\fs19\\cf2 ");
        push_rtf_escaped(&mut out, m);
        out.push_str("\\par\n");
    }
    for para in split_into_paragraphs(body) {
        out.push_str("\\pard\\sa160\\fs22\\cf3 ");
        push_rtf_escaped(&mut out, &para);
        out.push_str("\\par\n");
    }
    out.push('}');
    out
}

fn push_rtf_escaped(out: &mut String, text: &str) {
    for ch in text.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '{' => out.push_str("\\{"),
            '}' => out.push_str("\\}"),
            '\t' => out.push_str("\\tab "),
            c if c.is_ascii() && !c.is_ascii_control() => out.push(c),
            c if !c.is_control() => {
                // Encode non-ASCII Unicode scalars as signed 16-bit UTF-16 code units per RTF 1.9.
                let mut utf16 = [0u16; 2];
                for unit in c.encode_utf16(&mut utf16) {
                    let signed = *unit as i16;
                    out.push_str(&format!("\\u{signed}?"));
                }
            }
            _ => {}
        }
    }
}

/// Build a valid ECMA-376 OOXML Word (`.docx`) file as raw ZIP bytes (zero external crates).
#[must_use]
pub fn build_docx_bytes(title: &str, meta: &str, body: &str) -> Vec<u8> {
    const CONTENT_TYPES: &str = r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"#;

    const ROOT_RELS: &str = r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"#;

    const DOC_RELS: &str = r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"#;

    const STYLES_XML: &str = r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:docDefaults>
    <w:rPrDefault>
      <w:rPr>
        <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/>
        <w:color w:val="1F2937"/>
        <w:sz w:val="22"/>
        <w:szCs w:val="22"/>
      </w:rPr>
    </w:rPrDefault>
    <w:pPrDefault>
      <w:pPr>
        <w:spacing w:after="160" w:line="276" w:lineRule="auto"/>
      </w:pPr>
    </w:pPrDefault>
  </w:docDefaults>
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
  </w:style>
  <w:style w:type="paragraph" w:styleId="EqhoTitle">
    <w:name w:val="Eqho Title"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:spacing w:after="60"/></w:pPr>
    <w:rPr><w:b/><w:color w:val="111827"/><w:sz w:val="32"/><w:szCs w:val="32"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="EqhoMeta">
    <w:name w:val="Eqho Meta"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr>
      <w:spacing w:after="220"/>
      <w:pBdr><w:bottom w:val="single" w:sz="4" w:space="8" w:color="E5E7EB"/></w:pBdr>
    </w:pPr>
    <w:rPr><w:color w:val="6B7280"/><w:sz w:val="19"/><w:szCs w:val="19"/></w:rPr>
  </w:style>
</w:styles>"#;

    let mut doc_xml = String::from(
        r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
"#,
    );

    let t = title.trim();
    if !t.is_empty() {
        doc_xml.push_str(
            "    <w:p><w:pPr><w:pStyle w:val=\"EqhoTitle\"/></w:pPr><w:r><w:t xml:space=\"preserve\">",
        );
        push_xml_escaped(&mut doc_xml, t);
        doc_xml.push_str("</w:t></w:r></w:p>\n");
    }

    let m = meta.trim();
    if !m.is_empty() {
        doc_xml.push_str(
            "    <w:p><w:pPr><w:pStyle w:val=\"EqhoMeta\"/></w:pPr><w:r><w:t xml:space=\"preserve\">",
        );
        push_xml_escaped(&mut doc_xml, m);
        doc_xml.push_str("</w:t></w:r></w:p>\n");
    }

    for para in split_into_paragraphs(body) {
        doc_xml.push_str("    <w:p><w:r><w:t xml:space=\"preserve\">");
        push_xml_escaped(&mut doc_xml, &para);
        doc_xml.push_str("</w:t></w:r></w:p>\n");
    }

    doc_xml.push_str(
        "    <w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/></w:sectPr>\n\
  </w:body>\n\
</w:document>",
    );

    build_stored_zip(&[
        ("[Content_Types].xml", CONTENT_TYPES.as_bytes()),
        ("_rels/.rels", ROOT_RELS.as_bytes()),
        ("word/_rels/document.xml.rels", DOC_RELS.as_bytes()),
        ("word/styles.xml", STYLES_XML.as_bytes()),
        ("word/document.xml", doc_xml.as_bytes()),
    ])
}

fn push_xml_escaped(out: &mut String, text: &str) {
    for ch in text.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            // Strip illegal XML 1.0 control characters while preserving tabs/spaces/Unicode.
            '\t' => out.push('\t'),
            c if (c as u32) >= 0x20 => out.push(c),
            _ => {}
        }
    }
}

/// IEEE 802.3 CRC-32 checksum used by ZIP archives.
fn crc32(bytes: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFF_u32;
    for &b in bytes {
        crc ^= u32::from(b);
        for _ in 0..8 {
            let mask = (crc & 1).wrapping_neg();
            crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
        }
    }
    !crc
}

/// Build a standard PKWARE ZIP archive using method 0 (STORED) for all entries.
fn build_stored_zip(entries: &[(&str, &[u8])]) -> Vec<u8> {
    let mut out = Vec::new();
    let mut central_dir = Vec::new();
    // Fixed neutral DOS date/time (2026-01-01 00:00:00) for deterministic output.
    const DOS_TIME: u16 = 0;
    const DOS_DATE: u16 = ((2026 - 1980) << 9) | (1 << 5) | 1;
    const UTF8_FLAG: u16 = 0x0800;

    for &(name, data) in entries {
        let name_bytes = name.as_bytes();
        let local_offset = out.len() as u32;
        let checksum = crc32(data);
        let size = data.len() as u32;
        let name_len = name_bytes.len() as u16;

        // Local file header (30 bytes + filename + data)
        out.extend_from_slice(&0x0403_4B50_u32.to_le_bytes());
        out.extend_from_slice(&20u16.to_le_bytes()); // version needed: 2.0
        out.extend_from_slice(&UTF8_FLAG.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes()); // compression: STORED
        out.extend_from_slice(&DOS_TIME.to_le_bytes());
        out.extend_from_slice(&DOS_DATE.to_le_bytes());
        out.extend_from_slice(&checksum.to_le_bytes());
        out.extend_from_slice(&size.to_le_bytes());
        out.extend_from_slice(&size.to_le_bytes());
        out.extend_from_slice(&name_len.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes()); // extra len
        out.extend_from_slice(name_bytes);
        out.extend_from_slice(data);

        // Central directory header (46 bytes + filename)
        central_dir.extend_from_slice(&0x0201_4B50_u32.to_le_bytes());
        central_dir.extend_from_slice(&20u16.to_le_bytes()); // version made by
        central_dir.extend_from_slice(&20u16.to_le_bytes()); // version needed
        central_dir.extend_from_slice(&UTF8_FLAG.to_le_bytes());
        central_dir.extend_from_slice(&0u16.to_le_bytes()); // compression: STORED
        central_dir.extend_from_slice(&DOS_TIME.to_le_bytes());
        central_dir.extend_from_slice(&DOS_DATE.to_le_bytes());
        central_dir.extend_from_slice(&checksum.to_le_bytes());
        central_dir.extend_from_slice(&size.to_le_bytes());
        central_dir.extend_from_slice(&size.to_le_bytes());
        central_dir.extend_from_slice(&name_len.to_le_bytes());
        central_dir.extend_from_slice(&0u16.to_le_bytes()); // extra len
        central_dir.extend_from_slice(&0u16.to_le_bytes()); // comment len
        central_dir.extend_from_slice(&0u16.to_le_bytes()); // disk start
        central_dir.extend_from_slice(&0u16.to_le_bytes()); // internal attrs
        central_dir.extend_from_slice(&0u32.to_le_bytes()); // external attrs
        central_dir.extend_from_slice(&local_offset.to_le_bytes());
        central_dir.extend_from_slice(name_bytes);
    }

    let cd_offset = out.len() as u32;
    let cd_size = central_dir.len() as u32;
    let count = entries.len() as u16;
    out.extend_from_slice(&central_dir);

    // End of central directory record (22 bytes)
    out.extend_from_slice(&0x0605_4B50_u32.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out.extend_from_slice(&count.to_le_bytes());
    out.extend_from_slice(&count.to_le_bytes());
    out.extend_from_slice(&cd_size.to_le_bytes());
    out.extend_from_slice(&cd_offset.to_le_bytes());
    out.extend_from_slice(&0u16.to_le_bytes());
    out
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn docx_bytes_form_valid_zip_with_escaped_xml() {
        let bytes = build_docx_bytes(
            "Eqho Transcript",
            "2026-12-14 12:00 · Global Turbo · English",
            "Hello <world> & \"friends\"! Здравей свят.",
        );
        // ZIP local header magic + EOCD magic
        assert_eq!(&bytes[0..4], b"PK\x03\x04");
        assert!(bytes.windows(4).any(|w| w == b"PK\x05\x06"));
        let as_str = String::from_utf8_lossy(&bytes);
        assert!(as_str.contains("[Content_Types].xml"));
        assert!(as_str.contains("word/document.xml"));
        assert!(as_str.contains("Hello &lt;world&gt; &amp; &quot;friends&quot;! Здравей свят."));
    }

    #[test]
    fn rtf_and_markdown_and_paragraph_splitting_work() {
        let long = "Sentence one here. Sentence two here. Sentence three here. Sentence four here. Sentence five starts a new paragraph.";
        let paras = split_into_paragraphs(long);
        assert_eq!(paras.len(), 1); // under 550 chars stays one paragraph

        let very_long = "This is a realistic spoken sentence from a meeting recording. ".repeat(16);
        let big_paras = split_into_paragraphs(&very_long);
        assert!(big_paras.len() >= 2, "expected auto-paragraph split");

        let rtf = build_rtf("Eqho Transcript", "Meta", "Привет {world}\\test");
        assert!(rtf.starts_with("{\\rtf1"));
        assert!(rtf.contains("\\{world\\}\\\\test"));
        assert!(rtf.contains("\\u1055?")); // Cyrillic 'П'

        let md = build_markdown("Eqho Transcript", "Meta", "Line one.\nLine two.");
        assert!(md.contains("# Eqho Transcript"));
        assert!(md.contains("*Meta*"));
        assert!(md.contains("Line one.\n\nLine two."));
    }

    #[test]
    fn friendly_app_names_and_file_write_work() {
        assert_eq!(friendly_app_name_from_path(Path::new("C:\\Program Files\\Notepad++\\notepad++.exe")), "Notepad++");
        assert_eq!(friendly_app_name_from_path(Path::new("C:\\Program Files\\LibreOffice\\program\\swriter.exe")), "LibreOffice Writer");
        assert_eq!(friendly_app_name_from_path(Path::new("/usr/bin/obsidian")), "Obsidian");

        assert_eq!(
            recommended_format_for_app(Path::new("C:\\Program Files\\Notepad++\\notepad++.exe"), "docx"),
            "txt"
        );
        assert_eq!(
            recommended_format_for_app(Path::new("C:\\Program Files\\Notepad++\\notepad++.exe"), "md"),
            "md"
        );
        assert_eq!(
            recommended_format_for_app(Path::new("/usr/bin/obsidian"), "docx"),
            "md"
        );
        assert_eq!(
            recommended_format_for_app(Path::new("C:\\Program Files\\Microsoft Office\\WINWORD.EXE"), "docx"),
            "docx"
        );
        assert_eq!(short_format_badge("md"), ".md");
        assert_eq!(short_format_badge("txt"), ".txt");
        assert_eq!(short_format_badge("rtf"), ".rtf");
        assert_eq!(short_format_badge("docx"), ".docx");

        let dir = std::env::temp_dir().join(format!("eqho_docx_test_{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let p = write_transcript_document(&dir, "docx", "Eqho Transcript", "Meta", "Test body.").unwrap();
        assert!(p.is_file());
        assert_eq!(p.extension().and_then(|e| e.to_str()), Some("docx"));
        let _ = fs::remove_dir_all(&dir);
    }
}
