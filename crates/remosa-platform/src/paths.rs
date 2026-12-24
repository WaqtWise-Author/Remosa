//! Where the server keeps its identity key and paired-device list.

use std::io;
use std::path::{Path, PathBuf};

/// The folder's name, under the account's application data.
const APP_DIR: &str = "Remosa";

/// Default per-user config directory: `%APPDATA%\Remosa`.
///
/// Falls back to `./remosa-data` only when Windows reports no home directory at all (a bare service
/// account), so the server still starts.
pub fn default_config_dir() -> PathBuf {
    resolve_config_dir(dirs::config_dir())
}

fn resolve_config_dir(config_dir: Option<PathBuf>) -> PathBuf {
    let Some(base) = config_dir else {
        return PathBuf::from("./remosa-data");
    };
    base.join(APP_DIR)
}

/// Creates `dir` and any missing parents. One that already exists is left exactly as it is.
///
/// Under `%APPDATA%` it is private to the account already: that is what the folder it inherits its
/// permissions from allows.
pub fn ensure_config_dir(dir: &Path) -> io::Result<()> {
    std::fs::create_dir_all(dir)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dir_is_namespaced_under_the_accounts_config_dir() {
        let dir = resolve_config_dir(Some(PathBuf::from("/cfg")));
        assert!(dir.starts_with("/cfg"));
        assert_eq!(dir.file_name().unwrap(), "Remosa");
    }

    #[test]
    fn no_home_directory_falls_back_to_a_local_folder() {
        assert_eq!(resolve_config_dir(None), PathBuf::from("./remosa-data"));
    }

    #[test]
    fn default_dir_resolves_on_this_machine() {
        let dir = default_config_dir();
        assert!(dir.ends_with(APP_DIR) || dir == Path::new("./remosa-data"));
    }

    fn scratch(tag: &str) -> PathBuf {
        std::env::temp_dir().join(format!("remosa_paths_{tag}_{}", std::process::id()))
    }

    #[test]
    fn ensure_config_dir_creates_nested_directories_and_is_idempotent() {
        let root = scratch("nested");
        let _ = std::fs::remove_dir_all(&root);
        let leaf = root.join("a").join("b");
        ensure_config_dir(&leaf).unwrap();
        assert!(leaf.is_dir());
        ensure_config_dir(&leaf).unwrap();
        std::fs::remove_dir_all(&root).unwrap();
    }
}
