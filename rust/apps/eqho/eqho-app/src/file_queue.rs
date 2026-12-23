//! Audio files waiting to be transcribed, one after the other.
//!
//! Files arrive from "Select audio", from a drop on the window, or from the file manager. They all
//! take the same path, so limits, messages and order are the same for each.

use std::collections::VecDeque;
use std::path::{Path, PathBuf};

use eqho_engine::wav_source::{AUDIO_EXTENSIONS, AUDIO_TYPES_LABEL};

#[derive(Debug, Default)]
pub struct FileQueue {
    waiting: VecDeque<PathBuf>,
    /// One plain sentence for each file that could not be used, shown when the line is empty.
    problems: Vec<String>,
}

impl FileQueue {
    /// Put the files Eqho can open at the end of the line and note a problem for every other one.
    pub fn add(&mut self, paths: impl IntoIterator<Item = PathBuf>) {
        for path in paths {
            if let Some(problem) = problem_with(&path) {
                self.problems.push(problem);
            } else if !self.waiting.contains(&path) {
                self.waiting.push_back(path);
            }
        }
    }

    /// The next file, still in line.
    pub fn peek(&self) -> Option<&Path> {
        self.waiting.front().map(PathBuf::as_path)
    }

    /// Take the next file out of the line.
    pub fn next(&mut self) -> Option<PathBuf> {
        self.waiting.pop_front()
    }

    pub fn len(&self) -> usize {
        self.waiting.len()
    }

    /// Forget all waiting files, for example when the free minutes are used up.
    pub fn clear(&mut self) {
        self.waiting.clear();
        self.problems.clear();
    }

    /// Keep the message of a file that failed while others are still waiting.
    pub fn note_problem(&mut self, path: &Path, error: &str) {
        self.problems
            .push(format!("{}: {error}", display_name(path)));
    }

    /// All problems as one text, and start over.
    pub fn take_problems(&mut self) -> Option<String> {
        const MAX_SHOWN: usize = 3;
        let all = std::mem::take(&mut self.problems);
        if all.is_empty() {
            return None;
        }
        let mut text = all[..all.len().min(MAX_SHOWN)].join("\n");
        if all.len() > MAX_SHOWN {
            text.push_str(&format!("\nand {} more", all.len() - MAX_SHOWN));
        }
        Some(text)
    }
}

/// File name for messages, or the whole path when it has none.
pub fn display_name(path: &Path) -> String {
    path.file_name().map_or_else(
        || path.display().to_string(),
        |n| n.to_string_lossy().into_owned(),
    )
}

/// Why Eqho cannot open this file, or `None` when it can try.
fn problem_with(path: &Path) -> Option<String> {
    let name = display_name(path);
    if path.is_dir() {
        return Some(format!(
            "\"{name}\" is a folder. Add the audio files inside it instead."
        ));
    }
    if !path.is_file() {
        return Some(format!("\"{name}\" could not be found."));
    }
    // A file without an ending may still be audio: the decoder looks at the content.
    let ext = path.extension()?.to_string_lossy().to_ascii_lowercase();
    (!AUDIO_EXTENSIONS.contains(&ext.as_str())).then(|| {
        format!("Eqho can't open \"{name}\". It reads {AUDIO_TYPES_LABEL}.")
    })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn dir_with(name: &str, files: &[&str]) -> (PathBuf, Vec<PathBuf>) {
        let dir = std::env::temp_dir().join(format!("eqho_queue_{name}_{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let paths = files
            .iter()
            .map(|f| {
                let p = dir.join(f);
                std::fs::write(&p, b"x").unwrap();
                p
            })
            .collect();
        (dir, paths)
    }

    #[test]
    fn files_wait_in_order_and_only_once() {
        let (dir, files) = dir_with("order", &["one.mp3", "TWO.WAV", "voice note.opus", "no-ending"]);
        let mut q = FileQueue::default();
        q.add(files.clone());
        q.add([files[1].clone()]);
        assert_eq!(q.len(), 4);
        assert_eq!(q.peek(), Some(files[0].as_path()));
        let order: Vec<_> = std::iter::from_fn(|| q.next()).collect();
        assert_eq!(order, files);
        assert_eq!(q.len(), 0);
        assert_eq!(q.take_problems(), None);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn other_files_get_a_plain_message_with_their_name() {
        let (dir, files) = dir_with("other", &["notes.pdf", "talk.m4a"]);
        let mut q = FileQueue::default();
        q.add(files.iter().cloned().chain([
            dir.clone(),
            dir.join("gone.mp3"),
        ]));
        assert_eq!(q.next(), Some(files[1].clone()));
        assert_eq!(q.len(), 0);
        let text = q.take_problems().unwrap();
        assert!(text.contains("Eqho can't open \"notes.pdf\". It reads MP3"), "{text}");
        assert!(text.contains("is a folder"), "{text}");
        assert!(text.contains("\"gone.mp3\" could not be found."), "{text}");
        assert_eq!(q.take_problems(), None, "shown once");
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn many_problems_stay_short() {
        let mut q = FileQueue::default();
        for i in 0..5 {
            q.note_problem(Path::new(&format!("/x/{i}.mp3")), "no speech");
        }
        let text = q.take_problems().unwrap();
        assert_eq!(text.lines().count(), 4);
        assert!(text.ends_with("and 2 more"), "{text}");
    }
}
