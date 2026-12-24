//! How this copy of Remosa was installed, which decides how it can be updated.
//!
//! A program that its installer put in place can be replaced by the next installer. Anything else (a build from
//! source, a copy run from the Downloads folder) is left alone: it says there is a new version, and where to get it.

use std::path::{Path, PathBuf};

/// How this copy was installed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Kind {
    /// By the installer (it lives in the person's own program folder).
    WindowsInstaller,
    /// Anything that is not updated by Remosa itself, and why not, in words for the person.
    Unsupported(String),
}

/// The facts [`classify`] decides from, so that it can be tried without being installed anywhere.
#[derive(Debug, Clone)]
pub struct Facts {
    /// The processor, as Rust names it (`x86_64`, `aarch64`).
    pub arch: String,
    /// Where the running program file is.
    pub exe: PathBuf,
    /// `%LOCALAPPDATA%`.
    pub local_app_data: Option<PathBuf>,
}

/// Works out how the program in `facts` was installed.
pub fn classify(facts: &Facts) -> Kind {
    let unsupported = |why: &str| Kind::Unsupported(why.to_owned());

    if is_build_folder(&facts.exe) {
        return unsupported("This is a build from source, which a build from source updates.");
    }
    if facts.arch != "x86_64" {
        return unsupported("There is no Remosa for this kind of processor yet.");
    }
    let installed = facts
        .local_app_data
        .as_ref()
        .map(|base| base.join("Programs").join("Remosa"));
    match installed {
        Some(folder) if starts_with_ignoring_case(&facts.exe, &folder) => Kind::WindowsInstaller,
        _ => unsupported(
            "This copy of Remosa was not put here by its installer, so it cannot replace itself. \
             Run the new installer.",
        ),
    }
}

/// `cargo run` and `cargo build` leave the program here; replacing it would only confuse a developer.
fn is_build_folder(exe: &Path) -> bool {
    let parts: Vec<_> = exe
        .components()
        .map(|c| c.as_os_str().to_string_lossy().into_owned())
        .collect();
    let profile = |name: &str| matches!(name, "debug" | "release");
    // target\release\, and target\<target>\release\ for a build that names its target.
    parts.windows(2).any(|p| p[0] == "target" && profile(&p[1]))
        || parts.windows(3).any(|p| p[0] == "target" && profile(&p[2]))
}

fn starts_with_ignoring_case(path: &Path, folder: &Path) -> bool {
    // `\\?\C:\...` is the same place as `C:\...`.
    let lower = |p: &Path| {
        let text = p.to_string_lossy().replace('/', "\\").to_lowercase();
        text.strip_prefix("\\\\?\\")
            .map_or(text.clone(), str::to_owned)
    };
    let (path, folder) = (lower(path), lower(folder));
    path.strip_prefix(&folder)
        .is_some_and(|rest| rest.starts_with('\\'))
}

impl Kind {
    /// The file of release `version` (such as `2.0.0-alpha.4`) that updates this kind of install.
    pub fn asset_name(&self, version: &str) -> Option<String> {
        match self {
            Kind::WindowsInstaller => Some(format!("remosa-v{version}-windows-x86_64-setup.exe")),
            Kind::Unsupported(_) => None,
        }
    }

    /// Whether Remosa can install an update itself.
    pub fn can_update_itself(&self) -> bool {
        !matches!(self, Kind::Unsupported(_))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn facts(exe: &str) -> Facts {
        Facts {
            arch: "x86_64".into(),
            exe: PathBuf::from(exe),
            local_app_data: Some(PathBuf::from(r"C:\Users\Me\AppData\Local")),
        }
    }

    const INSTALLED: &str = r"C:\Users\Me\AppData\Local\Programs\Remosa\remosa.exe";

    #[test]
    fn the_installer_puts_the_program_in_the_persons_program_folder() {
        assert_eq!(classify(&facts(INSTALLED)), Kind::WindowsInstaller);
        // Windows does not care about capitals in a path.
        assert_eq!(
            classify(&facts(
                r"c:\users\me\appdata\local\programs\REMOSA\Remosa.exe"
            )),
            Kind::WindowsInstaller
        );
    }

    #[test]
    fn a_path_in_the_long_form_is_the_same_place() {
        assert_eq!(
            classify(&facts(&format!(r"\\?\{INSTALLED}"))),
            Kind::WindowsInstaller
        );
    }

    #[test]
    fn a_program_run_from_the_downloads_folder_is_left_alone() {
        for exe in [
            r"C:\Users\Me\Downloads\remosa-windows-x86_64.exe",
            r"C:\Users\Me\AppData\Local\Programs\RemosaEvil\remosa.exe",
            r"C:\Users\Me\AppData\Local\Programs\Remosa",
        ] {
            assert!(
                matches!(classify(&facts(exe)), Kind::Unsupported(_)),
                "{exe}"
            );
        }
        let mut no_folder = facts(INSTALLED);
        no_folder.local_app_data = None;
        assert!(matches!(classify(&no_folder), Kind::Unsupported(_)));
    }

    #[test]
    fn a_program_that_cargo_built_is_never_replaced() {
        for folder in [
            r"target\debug",
            r"target\release",
            r"target\x86_64-pc-windows-msvc\release",
        ] {
            // Even in the folder that the installer uses.
            let exe = format!(r"C:\Users\Me\AppData\Local\Programs\Remosa\{folder}\remosa.exe");
            let Kind::Unsupported(why) = classify(&facts(&exe)) else {
                panic!("{exe}");
            };
            assert!(why.contains("build from source"), "{exe}: {why}");
        }
    }

    #[test]
    fn there_is_no_build_for_other_processors_yet() {
        let mut arm = facts(INSTALLED);
        arm.arch = "aarch64".into();
        assert!(matches!(classify(&arm), Kind::Unsupported(_)));
    }

    #[test]
    fn the_installer_is_the_file_of_the_release_that_updates_an_installed_copy() {
        assert_eq!(
            Kind::WindowsInstaller.asset_name("2.0.0-alpha.4").unwrap(),
            "remosa-v2.0.0-alpha.4-windows-x86_64-setup.exe"
        );
        assert_eq!(
            Kind::Unsupported("x".into()).asset_name("2.0.0-alpha.4"),
            None
        );
    }
}
