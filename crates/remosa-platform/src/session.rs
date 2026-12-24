//! What the computer's own screen is doing (somebody is using it, it is locked, nobody has signed in), and starting
//! a program there from a service, which itself runs where there is no screen.

use crate::wide::wide;
use std::io;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
use std::path::Path;
use windows_sys::Win32::Foundation::{HANDLE, WAIT_TIMEOUT};
use windows_sys::Win32::Security::{
    DuplicateTokenEx, SecurityImpersonation, SetTokenInformation, TokenPrimary, TokenSessionId,
    TOKEN_ADJUST_DEFAULT, TOKEN_ADJUST_SESSIONID, TOKEN_ASSIGN_PRIMARY, TOKEN_DUPLICATE,
    TOKEN_QUERY,
};
use windows_sys::Win32::System::RemoteDesktop::{
    WTSFreeMemory, WTSGetActiveConsoleSessionId, WTSQuerySessionInformationW, WTSSessionInfoEx,
    WTSINFOEXW, WTS_SESSIONSTATE_LOCK,
};
use windows_sys::Win32::System::Threading::{
    CreateProcessAsUserW, GetCurrentProcess, OpenProcessToken, TerminateProcess,
    WaitForSingleObject, CREATE_NO_WINDOW, PROCESS_INFORMATION, STARTUPINFOW,
};

/// What the computer's own screen is doing. The number is Windows' for the session that is on it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Scene {
    /// Windows is between sessions, or would not say.
    Nothing,
    /// Nobody has signed in: the computer has just started, or the person has signed out.
    NobodySignedIn(u32),
    /// Somebody is signed in and the computer is locked.
    Locked(u32),
    /// Somebody is signed in and using it.
    InUse(u32),
}

impl Scene {
    /// Whether whoever is in front of the computer has yet to show that they may use it.
    pub fn is_locked(self) -> bool {
        matches!(self, Self::Locked(_) | Self::NobodySignedIn(_))
    }
}

/// What the computer's own screen is doing now.
pub fn scene() -> Scene {
    // SAFETY: takes no arguments.
    let session = unsafe { WTSGetActiveConsoleSessionId() };
    if session == u32::MAX {
        return Scene::Nothing;
    }
    let mut data = std::ptr::null_mut();
    let mut size = 0u32;
    // SAFETY: both out pointers are valid. The buffer is read only when it is as big as what it should hold, and is
    // freed once.
    unsafe {
        let ok = WTSQuerySessionInformationW(
            std::ptr::null_mut(),
            session,
            WTSSessionInfoEx,
            &mut data,
            &mut size,
        );
        if ok == 0 || data.is_null() {
            return Scene::Nothing;
        }
        let scene = if size as usize >= size_of::<WTSINFOEXW>() {
            let info = data.cast::<WTSINFOEXW>().read_unaligned();
            if info.Level == 1 {
                let level = info.Data.WTSInfoExLevel1;
                read_scene(session, level.UserName[0] != 0, level.SessionFlags as u32)
            } else {
                Scene::Nothing
            }
        } else {
            Scene::Nothing
        };
        WTSFreeMemory(data.cast());
        scene
    }
}

/// Anything that is not certainly locked counts as in use, where nothing may be typed.
fn read_scene(session: u32, somebody: bool, flags: u32) -> Scene {
    match (somebody, flags) {
        (false, _) => Scene::NobodySignedIn(session),
        (true, WTS_SESSIONSTATE_LOCK) => Scene::Locked(session),
        (true, _) => Scene::InUse(session),
    }
}

/// A program started with [`start_as_system`]. It is ended when this is dropped.
pub struct Started {
    process: OwnedHandle,
    id: u32,
}

impl Started {
    pub fn id(&self) -> u32 {
        self.id
    }

    pub fn is_running(&self) -> bool {
        // SAFETY: the handle is open for as long as `self` lives.
        unsafe { WaitForSingleObject(self.process.as_raw_handle(), 0) == WAIT_TIMEOUT }
    }
}

impl Drop for Started {
    fn drop(&mut self) {
        // SAFETY: as above. One that has ended already is not harmed by it.
        unsafe { TerminateProcess(self.process.as_raw_handle(), 0) };
    }
}

/// Starts `exe` with `args` on the sign-in page's desktop of `session`, as the system itself. Only a service that
/// runs as the system can. The arguments must be plain: they are not quoted.
pub fn start_as_system(session: u32, exe: &Path, args: &str) -> io::Result<Started> {
    fn check(ok: i32) -> io::Result<()> {
        if ok == 0 {
            Err(io::Error::last_os_error())
        } else {
            Ok(())
        }
    }
    let application = wide(exe);
    let mut command = wide(format!("\"{}\" {args}", exe.display()));
    let mut desktop = wide("winsta0\\Winlogon");

    // SAFETY: every pointer is to a value that outlives its call, sizes match what they describe, and each handle
    // that comes back is owned (and so closed once) as soon as it is known to be good.
    unsafe {
        let mut own: HANDLE = std::ptr::null_mut();
        check(OpenProcessToken(
            GetCurrentProcess(),
            TOKEN_DUPLICATE | TOKEN_QUERY,
            &mut own,
        ))?;
        let own = OwnedHandle::from_raw_handle(own);
        let mut token: HANDLE = std::ptr::null_mut();
        check(DuplicateTokenEx(
            own.as_raw_handle(),
            TOKEN_ASSIGN_PRIMARY
                | TOKEN_DUPLICATE
                | TOKEN_QUERY
                | TOKEN_ADJUST_DEFAULT
                | TOKEN_ADJUST_SESSIONID,
            std::ptr::null(),
            SecurityImpersonation,
            TokenPrimary,
            &mut token,
        ))?;
        let token = OwnedHandle::from_raw_handle(token);
        check(SetTokenInformation(
            token.as_raw_handle(),
            TokenSessionId,
            (&raw const session).cast(),
            size_of::<u32>() as u32,
        ))?;

        let mut startup: STARTUPINFOW = std::mem::zeroed();
        startup.cb = size_of::<STARTUPINFOW>() as u32;
        startup.lpDesktop = desktop.as_mut_ptr();
        let mut started: PROCESS_INFORMATION = std::mem::zeroed();
        check(CreateProcessAsUserW(
            token.as_raw_handle(),
            application.as_ptr(),
            command.as_mut_ptr(),
            std::ptr::null(),
            std::ptr::null(),
            0,
            CREATE_NO_WINDOW,
            std::ptr::null(),
            std::ptr::null(),
            &startup,
            &mut started,
        ))?;
        drop(OwnedHandle::from_raw_handle(started.hThread));
        Ok(Started {
            process: OwnedHandle::from_raw_handle(started.hProcess),
            id: started.dwProcessId,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_session_that_says_so_is_locked() {
        assert_eq!(read_scene(1, true, 0), Scene::Locked(1));
        assert_eq!(read_scene(1, true, 1), Scene::InUse(1));
        assert_eq!(read_scene(1, true, u32::MAX), Scene::InUse(1), "unknown");
        assert_eq!(read_scene(3, false, 1), Scene::NobodySignedIn(3));
        assert_eq!(read_scene(3, false, 0), Scene::NobodySignedIn(3));
    }

    #[test]
    fn this_computer_can_be_asked() {
        // What it says depends on where the tests run; that it answers at all does not.
        let _ = scene();
    }
}
