//! The service itself, as Windows runs it.

use crate::client;
use crate::install;
use crate::keeper::{self, Config, Helper, Machine, Nudge};
use crate::store::Store;
use crate::PIPE;
use remosa_platform::pipe::{self, Access};
use remosa_platform::session::{self, Scene, Started};
use std::ffi::OsString;
use std::io;
use std::os::windows::io::BorrowedHandle;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Notify;
use tracing::{error, info};
use windows_service::service::{
    ServiceAccess, ServiceControl, ServiceControlAccept, ServiceExitCode, ServiceState,
    ServiceStatus, ServiceType,
};
use windows_service::service_control_handler::{self, ServiceControlHandlerResult};
use windows_service::service_manager::{ServiceManager, ServiceManagerAccess};
use windows_service::{define_windows_service, service_dispatcher};

/// The service's name, as Windows knows it.
pub const NAME: &str = "RemosaSignIn";

/// What the program is started with to be the service, and to be its helper (with the name of a pipe after it).
pub const SERVICE_FLAG: &str = "--sign-in-service";
pub const HELPER_FLAG: &str = "--sign-in-helper";

define_windows_service!(entry, main);

/// Runs as the service until Windows stops it. Only Windows can start it: run by hand, this is an error.
pub fn run() -> Result<(), String> {
    service_dispatcher::start(NAME, entry)
        .map_err(|error| format!("this is started by Windows, as a service: {error}"))
}

fn main(_: Vec<OsString>) {
    if let Err(problem) = serve() {
        error!("the service stopped: {problem}");
    }
}

fn serve() -> Result<(), String> {
    let nudge = Nudge::default();
    let stop = Arc::new(Notify::new());
    let handler = {
        let (nudge, stop) = (nudge.clone(), Arc::clone(&stop));
        move |control| match control {
            ServiceControl::Stop | ServiceControl::Shutdown => {
                stop.notify_one();
                ServiceControlHandlerResult::NoError
            }
            // Somebody signed in or out, locked or unlocked the computer, or switched to another account.
            ServiceControl::SessionChange(_) => {
                nudge.nudge();
                ServiceControlHandlerResult::NoError
            }
            ServiceControl::Interrogate => ServiceControlHandlerResult::NoError,
            _ => ServiceControlHandlerResult::NotImplemented,
        }
    };
    let status = service_control_handler::register(NAME, handler).map_err(|e| e.to_string())?;
    let report = |state, code| {
        let running = state == ServiceState::Running;
        status
            .set_service_status(ServiceStatus {
                service_type: ServiceType::OWN_PROCESS,
                current_state: state,
                controls_accepted: if running {
                    ServiceControlAccept::STOP
                        | ServiceControlAccept::SHUTDOWN
                        | ServiceControlAccept::SESSION_CHANGE
                } else {
                    ServiceControlAccept::empty()
                },
                exit_code: ServiceExitCode::ServiceSpecific(code),
                checkpoint: 0,
                wait_hint: Duration::ZERO,
                process_id: None,
            })
            .map_err(|e| e.to_string())
    };

    report(ServiceState::Running, 0)?;
    info!(
        "the sign-in screen service {} is running",
        remosa_protocol::RELEASE_VERSION
    );
    let outcome = keep(nudge, stop);
    // An exit code that is not zero has Windows start it again (see `install`).
    report(ServiceState::Stopped, u32::from(outcome.is_err()))?;
    outcome
}

fn keep(nudge: Nudge, stop: Arc<Notify>) -> Result<(), String> {
    let config = Config {
        pipe: PIPE.to_owned(),
        access: Access::signed_in_people().map_err(|e| e.to_string())?,
        helper_access: Access::system_only().map_err(|e| e.to_string())?,
        store: Store::new(install::data_folder().map_err(|e| e.to_string())?),
        release: remosa_protocol::RELEASE_VERSION.to_owned(),
        discovery: true,
    };
    let runtime = tokio::runtime::Runtime::new().map_err(|e| e.to_string())?;
    let outcome = runtime
        .block_on(keeper::run(Arc::new(ThisComputer), config, nudge, stop))
        .map_err(|e| e.to_string());
    runtime.shutdown_timeout(Duration::from_secs(2));
    outcome
}

struct ThisComputer;

impl Machine for ThisComputer {
    fn scene(&self) -> Scene {
        session::scene()
    }

    fn start_helper(&self, session: u32, pipe: &str) -> io::Result<Box<dyn Helper>> {
        let exe = std::env::current_exe()?;
        let started = session::start_as_system(session, &exe, &format!("{HELPER_FLAG} {pipe}"))?;
        Ok(Box::new(Process(started)))
    }
}

struct Process(Started);

impl Helper for Process {
    fn id(&self) -> u32 {
        self.0.id()
    }

    fn is_running(&self) -> bool {
        self.0.is_running()
    }
}

/// The service that is installed on this computer, as the tray program sees it.
pub struct Installed;

impl Installed {
    fn status(&self) -> windows_service::Result<ServiceStatus> {
        ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT)?
            .open_service(NAME, ServiceAccess::QUERY_STATUS)?
            .query_status()
    }
}

impl client::Service for Installed {
    fn is_installed(&self) -> bool {
        self.status().is_ok()
    }

    fn made(&self, pipe: BorrowedHandle<'_>) -> bool {
        let service = self.status().ok().and_then(|status| status.process_id);
        service.is_some() && service == pipe::server_process(pipe).ok()
    }
}
