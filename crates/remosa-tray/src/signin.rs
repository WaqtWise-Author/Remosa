//! The tray program and the service that types on Windows' sign-in screen (see the crate `remosa-signin`): being that
//! service when Windows starts this program as one, installing it, and working with it.

use crate::app::Cli;
use crate::{fatal, logging};
use remosa_platform::elevate::{self, Outcome};
use remosa_platform::{create_input_backend, create_sign_in_backend, RecordingBackend};
use remosa_server::launch::{self, Input};
use remosa_server::{Server, ServerHandle};
use remosa_signin::client::{Link, State};
use remosa_signin::install::{self, INSTALL_FLAG, REMOVE_FLAG};
use remosa_signin::service::{self, Installed};
use remosa_signin::store::Share;
use remosa_signin::{helper, PIPE};
use std::path::PathBuf;
use std::process::ExitCode;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tracing::{error, warn};

/// How long the start of the program waits to hear whether the service is there.
const SETTLE: Duration = Duration::from_secs(2);

/// How often it is looked at whether other phones are paired now.
const SHARE_EVERY: Duration = Duration::from_secs(2);

/// How often, and for how long, opening the port is tried while the service is letting go of it.
const PORT_AGAIN: Duration = Duration::from_millis(300);
const PORT_TRIES: u32 = 15;

/// Does what the command line asks for if it has to do with the service, and gives the exit code. `None` if it asks
/// for the ordinary program.
pub fn run(cli: &Cli) -> Option<ExitCode> {
    if cli.sign_in_service || cli.sign_in_helper.is_some() {
        // Both write to the service's folder. Ordinary accounts can read it, which is what makes the log of use; it
        // holds what a phone's connection looks like and never what was typed.
        let folder = install::program_folder().ok();
        // Two programs cannot take turns with one file, so the helper has its own.
        let folder = match (&cli.sign_in_helper, folder) {
            (Some(_), Some(folder)) => {
                let folder = folder.join("helper");
                let _ = std::fs::create_dir_all(&folder);
                Some(folder)
            }
            (_, folder) => folder,
        };
        logging::init(cli.verbose, folder.as_deref());
    }
    let outcome = if cli.sign_in_service {
        service::run()
    } else if let Some(pipe) = &cli.sign_in_helper {
        helper::run(pipe, create_sign_in_backend()).map_err(|error| error.to_string())
    } else if cli.install_sign_in || cli.remove_sign_in {
        let outcome = if cli.install_sign_in {
            install::install()
        } else {
            install::remove()
        };
        if let Err(problem) = &outcome {
            let what = if cli.install_sign_in { "on" } else { "off" };
            let message =
                format!("Typing on the sign-in screen could not be turned {what}: {problem}.");
            if cli.quiet {
                eprintln!("remosa: {message}");
            } else {
                fatal::show(&message);
            }
        }
        return Some(exit_code(outcome.is_ok()));
    } else {
        return None;
    };
    if let Err(problem) = &outcome {
        error!("{problem}");
    }
    Some(exit_code(outcome.is_ok()))
}

fn exit_code(good: bool) -> ExitCode {
    if good {
        ExitCode::SUCCESS
    } else {
        ExitCode::FAILURE
    }
}

/// What the page says about it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignInView {
    pub phase: Phase,
    /// Why the last thing that was asked for did not happen, or what is wrong.
    pub message: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    /// Not known yet.
    Unknown,
    Off,
    On,
    /// It works, or would, but is from another release than this program.
    Outdated,
    /// It is installed and does not answer, or cannot be understood.
    Problem,
    /// Windows is asking the person for an administrator, or it is being installed or removed.
    Busy,
}

impl Phase {
    /// The page's word for it.
    pub fn name(self) -> &'static str {
        match self {
            Phase::Unknown => "unknown",
            Phase::Off => "off",
            Phase::On => "on",
            Phase::Outdated => "outdated",
            Phase::Problem => "problem",
            Phase::Busy => "busy",
        }
    }
}

fn describe(state: &State, asked: &Asked) -> SignInView {
    if asked.busy {
        return SignInView {
            phase: Phase::Busy,
            message: None,
        };
    }
    let (phase, problem) = match state {
        State::Unknown => (Phase::Unknown, None),
        State::NotInstalled => (Phase::Off, None),
        State::Unreachable(why) => (Phase::Problem, Some(format!("({why})"))),
        State::Connected { usable: false, .. } => (Phase::Problem, None),
        State::Connected { release, .. } if release != remosa_protocol::RELEASE_VERSION => {
            (Phase::Outdated, None)
        }
        State::Connected { .. } => (Phase::On, None),
    };
    SignInView {
        phase,
        message: asked.message.clone().or(problem),
    }
}

/// What the person last asked for on the page.
#[derive(Debug, Default)]
struct Asked {
    busy: bool,
    message: Option<String>,
}

/// The tray program's hold on the service.
#[derive(Clone)]
pub struct SignIn {
    link: Link,
    asked: Arc<Mutex<Asked>>,
}

impl SignIn {
    /// Finds out whether the service is there. While it is, being connected is also what makes it let go of the port
    /// that phones use, so this comes before the server.
    pub async fn connect() -> Self {
        let link = Link::start(PIPE.to_owned(), Arc::new(Installed));
        link.settled(SETTLE).await;
        Self {
            link,
            asked: Arc::default(),
        }
    }

    /// Starts the server, whose input goes to the service while the sign-in page is showing.
    pub async fn start_server(&self, options: launch::Options) -> Result<Server, String> {
        let mut tries = match self.link.state() {
            State::Connected { .. } => PORT_TRIES,
            _ => 1,
        };
        loop {
            let input = match options.input {
                Input::Discard => Box::new(RecordingBackend::new()),
                Input::System => self.link.behind(create_input_backend()),
            };
            let outcome = launch::start_with(options.clone(), input).await;
            tries -= 1;
            if outcome.is_ok() || tries == 0 {
                return outcome;
            }
            tokio::time::sleep(PORT_AGAIN).await;
        }
    }

    /// Keeps the service up to date with which phones are paired, for as long as the program runs.
    pub async fn keep_sharing(self, server: ServerHandle, identity: PathBuf, port: u16) {
        let identity = match remosa_crypto::IdentityStore::load_or_generate(&identity) {
            Ok((private, _)) => private,
            Err(error) => {
                warn!("could not read this PC's identity for the sign-in screen: {error}");
                return;
            }
        };
        loop {
            self.link.share(Share {
                identity,
                port,
                phones: server.paired_keys().await,
            });
            tokio::time::sleep(SHARE_EVERY).await;
        }
    }

    pub fn view(&self) -> SignInView {
        describe(&self.link.state(), &self.asked.lock().unwrap())
    }

    /// Turns it on or off. Windows asks the person first, so this does not wait; see [`view`](Self::view).
    pub fn set(&self, on: bool) {
        {
            let mut asked = self.asked.lock().unwrap();
            if asked.busy {
                return;
            }
            *asked = Asked {
                busy: true,
                message: None,
            };
        }
        let this = self.clone();
        std::thread::spawn(move || {
            let flag = if on { INSTALL_FLAG } else { REMOVE_FLAG };
            let message = match elevate::run_self(flag) {
                Ok(Outcome::Ended(0)) => None,
                // It has said why itself.
                Ok(Outcome::Ended(_)) => Some("The last try did not work.".to_owned()),
                Ok(Outcome::Declined) => {
                    Some("An administrator has to allow it, and Windows was told no.".to_owned())
                }
                Err(error) => Some(format!("Windows could not start it: {error}.")),
            };
            this.link.look_again();
            // Until the page would show what is true now.
            std::thread::sleep(Duration::from_millis(700));
            *this.asked.lock().unwrap() = Asked {
                busy: false,
                message,
            };
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use clap::Parser;

    fn connected(release: &str, usable: bool) -> State {
        State::Connected {
            release: release.to_owned(),
            usable,
        }
    }

    #[test]
    fn the_page_is_told_what_is_true() {
        let phase = |state: &State| describe(state, &Asked::default()).phase;
        assert_eq!(phase(&State::Unknown), Phase::Unknown);
        assert_eq!(phase(&State::NotInstalled), Phase::Off);
        assert_eq!(
            phase(&connected(remosa_protocol::RELEASE_VERSION, true)),
            Phase::On
        );
        assert_eq!(phase(&connected("0.0.1", true)), Phase::Outdated);
        assert_eq!(phase(&connected("0.0.1", false)), Phase::Problem);
        let broken = State::Unreachable("no answer".into());
        assert_eq!(phase(&broken), Phase::Problem);
        assert_eq!(
            describe(&broken, &Asked::default()).message.as_deref(),
            Some("(no answer)")
        );
    }

    #[test]
    fn a_no_is_said_and_asking_shows_as_busy() {
        let declined = Asked {
            busy: false,
            message: Some("No.".into()),
        };
        let view = describe(&State::NotInstalled, &declined);
        assert_eq!(view.phase, Phase::Off);
        assert_eq!(view.message.as_deref(), Some("No."));
        let busy = Asked {
            busy: true,
            message: None,
        };
        assert_eq!(describe(&State::NotInstalled, &busy).phase, Phase::Busy);
    }

    #[test]
    fn the_program_understands_what_the_service_and_the_installer_start_it_with() {
        let cli = |args: &[&str]| Cli::try_parse_from([&["remosa"], args].concat()).unwrap();
        assert!(cli(&[service::SERVICE_FLAG]).sign_in_service);
        assert!(cli(&[INSTALL_FLAG]).install_sign_in);
        assert!(cli(&[REMOVE_FLAG, "--quiet"]).remove_sign_in);
        let pipe = r"\\.\pipe\RemosaSignInHelper--Ab_9";
        assert_eq!(
            cli(&[service::HELPER_FLAG, pipe]).sign_in_helper.as_deref(),
            Some(pipe)
        );
        assert!(run(&cli(&["--background"])).is_none());
    }
}
