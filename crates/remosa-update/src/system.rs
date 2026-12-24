//! Starting the installer, behind a small interface so that what Remosa would run can be checked without running
//! it, and asking this computer how the running copy was installed.

use crate::kind::{self, Facts, Kind};
use std::ffi::OsStr;
use std::io;
use std::os::windows::process::CommandExt;
use std::process::{Command, Stdio};

/// What the updater runs.
pub trait Commands: Send + Sync {
    /// Starts `program` and does not wait. It goes on after this program has quit.
    fn spawn_detached(&self, program: &str, args: &[&OsStr]) -> io::Result<()>;
}

/// The real thing.
pub struct System;

impl Commands for System {
    fn spawn_detached(&self, program: &str, args: &[&OsStr]) -> io::Result<()> {
        const DETACHED_PROCESS: u32 = 0x0000_0008;
        const CREATE_NEW_PROCESS_GROUP: u32 = 0x0000_0200;
        Command::new(program)
            .args(args)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .creation_flags(DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP)
            .spawn()
            .map(drop)
    }
}

/// How the running copy of Remosa was installed.
pub fn detect() -> Kind {
    match std::env::current_exe() {
        // The path as it is: resolving it would give the long form (`\\?\C:\...`).
        Ok(exe) => kind::classify(&Facts {
            arch: std::env::consts::ARCH.to_owned(),
            exe,
            local_app_data: std::env::var_os("LOCALAPPDATA").map(Into::into),
        }),
        Err(error) => Kind::Unsupported(format!("Remosa cannot tell where it is: {error}")),
    }
}

#[cfg(test)]
pub(crate) mod fake {
    use super::*;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Mutex;

    /// Remembers what it was asked to start, and starts nothing.
    #[derive(Default)]
    pub struct Script {
        spawned: Mutex<Vec<String>>,
        refusing: AtomicBool,
    }

    impl Script {
        /// Whether starting a program fails from now on.
        pub fn refuse(&self, on: bool) {
            self.refusing.store(on, Ordering::SeqCst);
        }

        pub fn spawned(&self) -> Vec<String> {
            self.spawned.lock().unwrap().clone()
        }
    }

    impl Commands for Script {
        fn spawn_detached(&self, program: &str, args: &[&OsStr]) -> io::Result<()> {
            if self.refusing.load(Ordering::SeqCst) {
                return Err(io::Error::from(io::ErrorKind::PermissionDenied));
            }
            let mut line = program.to_owned();
            for arg in args {
                line.push(' ');
                line.push_str(&arg.to_string_lossy());
            }
            self.spawned.lock().unwrap().push(line);
            Ok(())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn this_computer_can_be_asked_how_remosa_was_installed() {
        // Under cargo the program is in target\, which is never replaced.
        assert!(matches!(detect(), Kind::Unsupported(_)));
    }
}
