//! Running this program again with an administrator's rights, which Windows asks the person for.

use crate::wide::wide;
use std::io;
use windows_sys::Win32::Foundation::{CloseHandle, GetLastError, ERROR_CANCELLED};
use windows_sys::Win32::System::Com::{
    CoInitializeEx, CoUninitialize, COINIT_APARTMENTTHREADED, COINIT_DISABLE_OLE1DDE,
};
use windows_sys::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject, INFINITE};
use windows_sys::Win32::UI::Shell::{
    ShellExecuteExW, SEE_MASK_NOASYNC, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW,
};
use windows_sys::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

/// How it went.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Outcome {
    /// It ran, and ended with this exit code.
    Ended(u32),
    /// The person said no.
    Declined,
}

/// Runs this program with the one argument `flag` as an administrator, and waits for it to end. It blocks for as
/// long as the person takes to answer, so call it from a thread of its own.
pub fn run_self(flag: &'static str) -> io::Result<Outcome> {
    let exe = wide(std::env::current_exe()?);
    let verb = wide("runas");
    let parameters = wide(flag);
    // SAFETY: the structure is zeroed (which is valid for it) and then filled in; every pointer in it is to a
    // zero-terminated string that outlives the call. The process handle that comes back is closed once.
    unsafe {
        let com = CoInitializeEx(
            std::ptr::null(),
            (COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE) as u32,
        );
        let mut info: SHELLEXECUTEINFOW = std::mem::zeroed();
        info.cbSize = size_of::<SHELLEXECUTEINFOW>() as u32;
        info.fMask = SEE_MASK_NOCLOSEPROCESS | SEE_MASK_NOASYNC;
        info.lpVerb = verb.as_ptr();
        info.lpFile = exe.as_ptr();
        info.lpParameters = parameters.as_ptr();
        info.nShow = SW_SHOWNORMAL;
        let started = ShellExecuteExW(&mut info);
        let error = GetLastError();
        if com >= 0 {
            CoUninitialize();
        }
        if started == 0 {
            return match error {
                ERROR_CANCELLED => Ok(Outcome::Declined),
                other => Err(io::Error::from_raw_os_error(other as i32)),
            };
        }
        if info.hProcess.is_null() {
            return Err(io::Error::other("Windows did not say how it went"));
        }
        let mut code = 0;
        WaitForSingleObject(info.hProcess, INFINITE);
        let known = GetExitCodeProcess(info.hProcess, &mut code);
        CloseHandle(info.hProcess);
        if known == 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(Outcome::Ended(code))
    }
}
