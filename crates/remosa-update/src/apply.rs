//! Putting a downloaded, checked update in place, and starting the new Remosa when the old one has quit.
//!
//! The installer that was downloaded does it all: this function starts it and returns, and the caller quits. The
//! installer asks a copy that is still running to quit, replaces it, and starts the new one. Nothing here runs
//! before the file's checksum has been checked (see [`crate::fetch`]).

use crate::kind::Kind;
use crate::system::Commands;
use std::ffi::OsStr;
use std::path::Path;

/// Why an update was not put in place.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum Error {
    /// This copy cannot replace itself, and why.
    #[error("{0}")]
    ByHand(String),
    #[error("The update did not install: {0}")]
    Failed(String),
}

/// What the update is installed into.
pub struct Plan<'a> {
    pub kind: &'a Kind,
    /// The downloaded file, already checked.
    pub file: &'a Path,
    /// Whether Remosa starts at login now: an update leaves that as it is.
    pub autostart: bool,
}

/// Installs the update. On `Ok` the installer is running and will start the new program when it is done: the caller
/// should quit now.
pub fn apply(commands: &dyn Commands, plan: &Plan<'_>) -> Result<(), Error> {
    match plan.kind {
        Kind::WindowsInstaller => run_installer(commands, plan),
        Kind::Unsupported(why) => Err(Error::ByHand(why.clone())),
    }
}

/// The installer is Inno Setup's: `/VERYSILENT` shows nothing, `/RELAUNCH=1` makes it start the program when it
/// is done (the installer asks the running one to quit first, as it always does), and `/MERGETASKS` keeps
/// starting at login the way the person has it.
fn run_installer(commands: &dyn Commands, plan: &Plan<'_>) -> Result<(), Error> {
    let tasks = if plan.autostart {
        "/MERGETASKS=autostart"
    } else {
        "/MERGETASKS=!autostart"
    };
    let args = [
        "/VERYSILENT",
        "/SUPPRESSMSGBOXES",
        "/NORESTART",
        "/RELAUNCH=1",
        tasks,
    ]
    .map(OsStr::new);
    commands
        .spawn_detached(&plan.file.to_string_lossy(), &args)
        .map_err(|error| Error::Failed(format!("The installer could not be started: {error}")))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::system::fake::Script;

    const FILE: &str = r"C:\tmp\remosa-v2.0.0-alpha.4-windows-x86_64-setup.exe";

    fn plan(kind: &Kind, autostart: bool) -> Plan<'_> {
        Plan {
            kind,
            file: Path::new(FILE),
            autostart,
        }
    }

    #[test]
    fn the_installer_runs_quietly_and_keeps_start_at_login_as_it_is() {
        let script = Script::default();
        apply(&script, &plan(&Kind::WindowsInstaller, true)).unwrap();
        apply(&script, &plan(&Kind::WindowsInstaller, false)).unwrap();
        assert_eq!(
            script.spawned(),
            [
                format!("{FILE} /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /RELAUNCH=1 /MERGETASKS=autostart"),
                format!("{FILE} /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /RELAUNCH=1 /MERGETASKS=!autostart"),
            ]
        );
    }

    #[test]
    fn an_installer_that_does_not_start_is_a_failure_with_its_reason() {
        let script = Script::default();
        script.refuse(true);
        let Error::Failed(why) = apply(&script, &plan(&Kind::WindowsInstaller, true)).unwrap_err()
        else {
            panic!("a failure");
        };
        assert!(why.contains("The installer could not be started"), "{why}");
        assert!(script.spawned().is_empty());
    }

    #[test]
    fn what_remosa_does_not_update_is_left_alone() {
        let script = Script::default();
        let kind = Kind::Unsupported("Run the new installer.".into());
        assert_eq!(
            apply(&script, &plan(&kind, true)).unwrap_err(),
            Error::ByHand("Run the new installer.".into())
        );
        assert!(script.spawned().is_empty());
    }
}
