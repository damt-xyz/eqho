//! Audio files handed to Eqho by the file manager ("Open with", "Transcribe with Eqho").
//!
//! Every start leaves its files in a small folder next to the settings before it looks for a
//! running Eqho. The one that runs picks them up, so it makes no difference whether it was already
//! open, is still starting, or was started ten times at once because ten files were selected.

use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const FOLDER: &str = "open-files";
const READY: &str = "files";
/// Older requests were never picked up. Nobody expects them to start by then.
const MAX_AGE: Duration = Duration::from_secs(10 * 60);

/// Leave `files` for the running Eqho, or for this one a moment later.
pub fn leave(config_dir: &Path, files: &[PathBuf]) -> std::io::Result<()> {
    if files.is_empty() {
        return Ok(());
    }
    let folder = config_dir.join(FOLDER);
    std::fs::create_dir_all(&folder)?;
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    let name = format!("{now:020}-{}", std::process::id());
    let mut content = Vec::new();
    for file in files {
        let file = std::path::absolute(file).unwrap_or_else(|_| file.clone());
        content.extend_from_slice(&path_to_bytes(&file));
        content.push(0);
    }
    // Rename last, so a half-written list is never read.
    let part = folder.join(format!("{name}.part"));
    std::fs::write(&part, content)?;
    std::fs::rename(&part, folder.join(format!("{name}.{READY}")))
}

/// Take all files that were left, oldest first. Each one is returned once.
#[must_use]
pub fn collect(config_dir: &Path) -> Vec<PathBuf> {
    let Ok(entries) = std::fs::read_dir(config_dir.join(FOLDER)) else {
        return Vec::new();
    };
    let mut lists: Vec<PathBuf> = entries.flatten().map(|e| e.path()).collect();
    lists.sort();
    let mut files = Vec::new();
    for list in lists {
        let too_old = std::fs::metadata(&list)
            .and_then(|m| m.modified())
            .is_ok_and(|t| t.elapsed().is_ok_and(|age| age > MAX_AGE));
        let ready = list.extension().is_some_and(|e| e == READY);
        if !ready && !too_old {
            continue;
        }
        let content = std::fs::read(&list);
        // Only use a list this call removed, so two readers never both start the same file.
        if std::fs::remove_file(&list).is_err() || too_old {
            continue;
        }
        files.extend(
            content
                .unwrap_or_default()
                .split(|b| *b == 0)
                .filter(|p| !p.is_empty())
                .map(path_from_bytes),
        );
    }
    files
}

#[cfg(unix)]
fn path_to_bytes(path: &Path) -> Vec<u8> {
    use std::os::unix::ffi::OsStrExt;
    path.as_os_str().as_bytes().to_vec()
}

#[cfg(unix)]
fn path_from_bytes(bytes: &[u8]) -> PathBuf {
    use std::os::unix::ffi::OsStrExt;
    PathBuf::from(std::ffi::OsStr::from_bytes(bytes))
}

#[cfg(not(unix))]
fn path_to_bytes(path: &Path) -> Vec<u8> {
    path.to_string_lossy().into_owned().into_bytes()
}

#[cfg(not(unix))]
fn path_from_bytes(bytes: &[u8]) -> PathBuf {
    PathBuf::from(String::from_utf8_lossy(bytes).into_owned())
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("eqho-open-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn files_are_handed_over_once_and_in_order() {
        let dir = temp_dir("order");
        assert!(collect(&dir).is_empty());
        let one = dir.join("Žurka, 24. 12.opus");
        let two = dir.join("call.m4a");
        let three = dir.join("音声.wav");
        leave(&dir, &[one.clone(), two.clone()]).unwrap();
        leave(&dir, std::slice::from_ref(&three)).unwrap();
        assert_eq!(collect(&dir), vec![one, two, three]);
        assert!(collect(&dir).is_empty());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_relative_name_becomes_a_full_path() {
        let dir = temp_dir("relative");
        leave(&dir, &[PathBuf::from("note.opus")]).unwrap();
        assert_eq!(
            collect(&dir),
            vec![std::env::current_dir().unwrap().join("note.opus")]
        );
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn half_written_and_forgotten_lists_are_not_used() {
        let dir = temp_dir("old");
        let folder = dir.join(FOLDER);
        std::fs::create_dir_all(&folder).unwrap();
        std::fs::write(folder.join("1.part"), b"/a.wav\0").unwrap();
        let old = folder.join("2.files");
        std::fs::write(&old, b"/b.wav\0").unwrap();
        std::fs::File::options()
            .write(true)
            .open(&old)
            .unwrap()
            .set_modified(SystemTime::now() - MAX_AGE - Duration::from_secs(5))
            .unwrap();
        assert!(collect(&dir).is_empty());
        assert!(folder.join("1.part").exists());
        assert!(!old.exists());
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
