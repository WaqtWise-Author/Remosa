//! Installing the service and taking it away again. Both need an administrator.
//!
//! The service runs with every right there is, so the program it runs must not be one that an ordinary program could
//! replace. Remosa itself is installed in the person's own folder, where anything they run could; so the service gets
//! a copy of its own under `Program Files`. The copy stays as it is until an administrator replaces it, and works
//! with newer versions of the tray program for as long as [`crate::wire::WIRE_VERSION`] is the same.

use crate::service::{NAME, SERVICE_FLAG};
use crate::store::Store;
use remosa_platform::folders;
use std::io;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};
use windows_service::service::{
    Service, ServiceAccess, ServiceAction, ServiceActionType, ServiceErrorControl,
    ServiceFailureActions, ServiceFailureResetPeriod, ServiceInfo, ServiceStartType, ServiceState,
    ServiceType,
};
use windows_service::service_manager::{ServiceManager, ServiceManagerAccess};

/// What the program is started with to do either.
pub const INSTALL_FLAG: &str = "--install-sign-in";
pub const REMOVE_FLAG: &str = "--remove-sign-in";

const DISPLAY_NAME: &str = "Remosa sign-in screen";
const DESCRIPTION: &str =
    "Lets phones paired with Remosa type on the Windows sign-in screen, where the PIN or password goes.";

/// How long the service has to stop.
const STOP_PATIENCE: Duration = Duration::from_secs(20);

/// Where the service's copy of the program is, and its log. Only an administrator can write there.
pub fn program_folder() -> io::Result<PathBuf> {
    Ok(folders::program_files()?.join("Remosa Sign-in"))
}

/// Where the service keeps this PC's identity and the paired phones: in the system account's own folder, which only
/// it and administrators can open.
pub fn data_folder() -> io::Result<PathBuf> {
    Ok(folders::system()?.join(r"config\systemprofile\Remosa"))
}

/// Installs the service, or brings it up to date with this program, and starts it.
pub fn install() -> Result<(), String> {
    let manager = manager(ServiceManagerAccess::CONNECT | ServiceManagerAccess::CREATE_SERVICE)?;
    let access = ServiceAccess::QUERY_STATUS
        | ServiceAccess::STOP
        | ServiceAccess::START
        | ServiceAccess::CHANGE_CONFIG;
    let existing = manager.open_service(NAME, access).ok();
    if let Some(service) = &existing {
        stop(service)?;
    }

    let folder = program_folder().map_err(|e| format!("cannot find Program Files: {e}"))?;
    let exe = folder.join("remosa.exe");
    std::env::current_exe()
        .and_then(|this| copy(&this, &exe))
        .map_err(|e| format!("cannot copy Remosa to {}: {e}", folder.display()))?;

    let info = ServiceInfo {
        name: NAME.into(),
        display_name: DISPLAY_NAME.into(),
        service_type: ServiceType::OWN_PROCESS,
        start_type: ServiceStartType::AutoStart,
        error_control: ServiceErrorControl::Normal,
        executable_path: exe.clone(),
        launch_arguments: vec![SERVICE_FLAG.into()],
        dependencies: vec![],
        // The system itself.
        account_name: None,
        account_password: None,
    };
    let service = match existing {
        Some(service) => service.change_config(&info).map(|()| service),
        None => manager.create_service(&info, access),
    }
    .map_err(|e| format!("Windows did not accept the service: {}", why(&e)))?;

    // Niceties, which are no reason to fail.
    let _ = service.set_description(DESCRIPTION);
    let _ = service.update_failure_actions(ServiceFailureActions {
        reset_period: ServiceFailureResetPeriod::After(Duration::from_secs(24 * 60 * 60)),
        reboot_msg: None,
        command: None,
        actions: Some(vec![
            ServiceAction {
                action_type: ServiceActionType::Restart,
                delay: Duration::from_secs(5),
            };
            3
        ]),
    });
    let _ = service.set_failure_actions_on_non_crash_failures(true);
    let _ = firewall(&rule_to_remove());
    if let Err(error) = firewall(&rule_to_add(&exe)) {
        eprintln!("remosa: could not allow the service through the firewall: {error}");
    }

    service
        .start::<&str>(&[])
        .map_err(|e| format!("the service was installed but did not start: {}", why(&e)))
}

/// Takes away everything [`install`] put there, and what the service kept. Doing it when there is nothing is fine.
pub fn remove() -> Result<(), String> {
    let manager = manager(ServiceManagerAccess::CONNECT)?;
    let access = ServiceAccess::QUERY_STATUS | ServiceAccess::STOP | ServiceAccess::DELETE;
    if let Ok(service) = manager.open_service(NAME, access) {
        stop(&service)?;
        service
            .delete()
            .map_err(|e| format!("Windows did not remove the service: {}", why(&e)))?;
    }
    let _ = firewall(&rule_to_remove());
    let forgotten = match data_folder() {
        Ok(folder) => Store::new(folder.clone()).clear().map_err(|e| {
            format!(
                "the service was removed, but what it kept in {} was not: {e}",
                folder.display()
            )
        }),
        Err(_) => Ok(()),
    };
    let folder = program_folder().map_err(|e| format!("cannot find Program Files: {e}"))?;
    retry(|| match std::fs::remove_dir_all(&folder) {
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        outcome => outcome,
    })
    .map_err(|e| {
        format!(
            "the service was removed, but its folder {} was not: {e}",
            folder.display()
        )
    })?;
    forgotten
}

fn manager(access: ServiceManagerAccess) -> Result<ServiceManager, String> {
    ServiceManager::local_computer(None::<&str>, access)
        .map_err(|e| format!("this needs an administrator: {}", why(&e)))
}

/// What Windows said, which the crate's own message leaves out.
fn why(error: &windows_service::Error) -> String {
    match error {
        windows_service::Error::Winapi(error) => error.to_string(),
        other => other.to_string(),
    }
}

/// Stops it and waits until it has, so that its files are free.
fn stop(service: &Service) -> Result<(), String> {
    let deadline = Instant::now() + STOP_PATIENCE;
    let mut asked = false;
    loop {
        match service.query_status() {
            Ok(status) if status.current_state == ServiceState::Stopped => return Ok(()),
            Ok(_) if Instant::now() < deadline => {}
            Ok(_) => return Err("the service did not stop".to_owned()),
            Err(error) => return Err(format!("cannot see the service: {}", why(&error))),
        }
        if !asked {
            // It refuses while it is starting, in which case it is asked again.
            asked = service.stop().is_ok();
        }
        std::thread::sleep(Duration::from_millis(100));
    }
}

/// Copies `this` over `to`, which may be let go of only a moment after the program in it has ended.
fn copy(this: &Path, to: &Path) -> io::Result<()> {
    if let Some(folder) = to.parent() {
        std::fs::create_dir_all(folder)?;
    }
    if this == to {
        return Ok(());
    }
    retry(|| std::fs::copy(this, to).map(drop))
}

fn retry(mut what: impl FnMut() -> io::Result<()>) -> io::Result<()> {
    for _ in 0..20 {
        if what().is_ok() {
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(250));
    }
    what()
}

/// Arguments of `netsh`. Phones on the same network may reach the service, and nobody further away. Whichever kind of
/// network Windows takes it for: many homes' Wi-Fi is marked "public".
fn rule_to_add(exe: &Path) -> Vec<String> {
    let mut args = rule("add");
    args.extend([
        "dir=in".to_owned(),
        "action=allow".to_owned(),
        "protocol=UDP".to_owned(),
        "remoteip=localsubnet".to_owned(),
        "profile=any".to_owned(),
        format!("program={}", exe.display()),
    ]);
    args
}

fn rule_to_remove() -> Vec<String> {
    rule("delete")
}

fn rule(what: &str) -> Vec<String> {
    let mut args: Vec<String> = ["advfirewall", "firewall", what, "rule"]
        .map(str::to_owned)
        .into();
    args.push(format!("name={DISPLAY_NAME}"));
    args
}

fn firewall(args: &[String]) -> io::Result<()> {
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    let status = Command::new(folders::system()?.join("netsh.exe"))
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW)
        .status()?;
    if status.success() {
        Ok(())
    } else {
        Err(io::Error::other(format!("netsh said {status}")))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_service_lives_where_only_an_administrator_can_write() {
        let programs = folders::program_files().unwrap();
        assert!(program_folder().unwrap().starts_with(programs));
        let system = folders::system().unwrap();
        assert!(data_folder().unwrap().starts_with(system));
    }

    #[test]
    fn the_firewall_lets_in_the_local_network_and_only_to_this_program() {
        let args = rule_to_add(Path::new(r"C:\Program Files\Remosa Sign-in\remosa.exe"));
        assert_eq!(args[..4], ["advfirewall", "firewall", "add", "rule"]);
        assert!(args.contains(&"remoteip=localsubnet".to_owned()));
        assert!(args.contains(&r"program=C:\Program Files\Remosa Sign-in\remosa.exe".to_owned()));
        // The same name, or uninstalling would leave the rule behind.
        assert_eq!(rule_to_remove()[4], args[4]);
    }
}
