//! What the person chose about the tray icon: whether it is there, and whether it is in one colour.

use crate::icon::Style;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::Mutex;

const FILE_NAME: &str = "tray.json";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Look {
    pub shown: bool,
    /// White or black, whichever the taskbar calls for, like Windows' own icons.
    pub monochrome: bool,
}

impl Default for Look {
    fn default() -> Self {
        Self {
            shown: true,
            monochrome: false,
        }
    }
}

impl Look {
    /// The icon to show, if any.
    pub fn style(self, light_taskbar: bool) -> Option<Style> {
        self.shown
            .then_some(match (self.monochrome, light_taskbar) {
                (false, _) => Style::Colour,
                (true, false) => Style::White,
                (true, true) => Style::Black,
            })
    }
}

/// The choice, kept in a small file in Remosa's folder.
pub struct Kept {
    path: PathBuf,
    now: Mutex<Look>,
}

impl Kept {
    /// A missing or unreadable file means the default.
    pub fn in_folder(folder: &Path) -> Self {
        let path = folder.join(FILE_NAME);
        let now = std::fs::read_to_string(&path)
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default();
        Self {
            path,
            now: Mutex::new(now),
        }
    }

    pub fn get(&self) -> Look {
        *self.now.lock().unwrap()
    }

    pub fn change(&self, change: impl FnOnce(&mut Look)) -> Result<(), String> {
        let mut now = self.now.lock().unwrap();
        let mut new = *now;
        change(&mut new);
        let text = serde_json::to_string(&new).map_err(|error| error.to_string())?;
        let staging = self.path.with_extension("json.new");
        std::fs::write(&staging, text + "\n")
            .and_then(|()| std::fs::rename(&staging, &self.path))
            .map_err(|error| format!("Remosa could not save the choice: {error}"))?;
        *now = new;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("remosa-look-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn the_icon_follows_the_choice_and_the_taskbar() {
        let look = |shown, monochrome| Look { shown, monochrome };
        assert_eq!(Look::default().style(true), Some(Style::Colour));
        assert_eq!(look(true, true).style(false), Some(Style::White));
        assert_eq!(look(true, true).style(true), Some(Style::Black));
        assert_eq!(look(false, true).style(false), None);
        assert_eq!(look(false, false).style(true), None);
    }

    #[test]
    fn a_choice_is_remembered_and_leaves_the_other_alone() {
        let dir = folder("a");
        let kept = Kept::in_folder(&dir);
        assert_eq!(kept.get(), Look::default());
        kept.change(|look| look.monochrome = true).unwrap();
        kept.change(|look| look.shown = false).unwrap();
        let expected = Look {
            shown: false,
            monochrome: true,
        };
        assert_eq!(kept.get(), expected);
        assert_eq!(Kept::in_folder(&dir).get(), expected, "after a restart");
        assert_eq!(std::fs::read_dir(&dir).unwrap().count(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_file_that_is_garbage_or_from_another_version_does_not_hide_the_icon() {
        let dir = folder("b");
        for text in ["not json", "{}", "{\"shown\":3}", "{\"other\":1}"] {
            std::fs::write(dir.join(FILE_NAME), text).unwrap();
            assert_eq!(Kept::in_folder(&dir).get(), Look::default(), "{text}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_choice_that_cannot_be_saved_is_not_made() {
        let kept = Kept::in_folder(&folder("c").join("not there"));
        assert!(kept.change(|look| look.shown = false).is_err());
        assert_eq!(kept.get(), Look::default());
    }
}
