//! Starting Remosa when the person logs in.
//!
//! What is written is a value under
//! `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run`. Only the current user's own
//! startup is touched, so nothing needs administrator rights, and turning it off puts everything back
//! as it was.

mod windows;

use crate::Result;
use std::path::PathBuf;

/// What starts at login: the program and the arguments to give it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Launch {
    pub exe: PathBuf,
    pub args: Vec<String>,
}

impl Launch {
    /// The running program itself, with these arguments.
    pub fn current(args: &[&str]) -> std::io::Result<Self> {
        Ok(Self {
            exe: std::env::current_exe()?,
            args: args.iter().map(|arg| (*arg).to_owned()).collect(),
        })
    }
}

/// Whether Remosa starts at login.
pub fn is_enabled() -> bool {
    windows::is_enabled()
}

/// Makes Remosa start at login, replacing an entry that is already there (which is how an entry
/// that points at an old location is put right).
pub fn enable(launch: &Launch) -> Result<()> {
    windows::enable(launch)
}

/// Stops Remosa starting at login. Does nothing if it did not.
pub fn disable() -> Result<()> {
    windows::disable()
}

/// If Remosa starts at login, makes sure the entry points at `launch`: a program that was moved or
/// updated in place keeps starting. Does nothing when starting at login is off.
pub fn refresh(launch: &Launch) -> Result<()> {
    if is_enabled() {
        enable(launch)?;
    }
    Ok(())
}
