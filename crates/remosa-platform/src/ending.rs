//! Putting the computer to sleep, starting it again, and shutting it down.

use crate::wide::wide;
use std::io;
use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
use windows_sys::Win32::Foundation::{ERROR_NOT_SUPPORTED, ERROR_SUCCESS, HANDLE, LUID};
use windows_sys::Win32::Security::{
    AdjustTokenPrivileges, LookupPrivilegeValueW, LUID_AND_ATTRIBUTES, SE_PRIVILEGE_ENABLED,
    TOKEN_ADJUST_PRIVILEGES, TOKEN_PRIVILEGES, TOKEN_QUERY,
};
use windows_sys::Win32::System::Power::{
    GetPwrCapabilities, IsPwrHibernateAllowed, SetSuspendState, SYSTEM_POWER_CAPABILITIES,
};
use windows_sys::Win32::System::Shutdown::{
    ExitWindowsEx, EWX_POWEROFF, EWX_REBOOT, EXIT_WINDOWS_FLAGS, SHTDN_REASON_FLAG_PLANNED,
    SHTDN_REASON_MAJOR_OTHER, SHTDN_REASON_MINOR_OTHER,
};
use windows_sys::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    PostMessageW, HWND_BROADCAST, SC_MONITORPOWER, WM_SYSCOMMAND,
};

/// How this computer sleeps.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Sleep {
    /// Everything but the memory is switched off.
    Suspended,
    /// It never quite stops ("Modern Standby"), and sleeps whenever its screen is off.
    ScreenOff,
    Never,
}

fn how_it_sleeps(can: &SYSTEM_POWER_CAPABILITIES) -> Sleep {
    if can.SystemS1 || can.SystemS2 || can.SystemS3 {
        Sleep::Suspended
    } else if can.AoAc {
        Sleep::ScreenOff
    } else {
        Sleep::Never
    }
}

/// Whether hibernation is there and switched on in Windows.
pub fn can_hibernate() -> bool {
    // SAFETY: takes nothing and only looks.
    unsafe { IsPwrHibernateAllowed() }
}

/// Puts the computer to sleep. This may return only once it is awake again.
pub fn sleep() -> io::Result<()> {
    // SAFETY: plain data, for which all zeros is a value; it is filled in during the call.
    let mut can: SYSTEM_POWER_CAPABILITIES = unsafe { std::mem::zeroed() };
    // SAFETY: as above.
    if !unsafe { GetPwrCapabilities(&mut can) } {
        return Err(io::Error::last_os_error());
    }
    match how_it_sleeps(&can) {
        Sleep::Suspended => suspend(false),
        Sleep::ScreenOff => screen_off(),
        Sleep::Never => Err(io::Error::from_raw_os_error(ERROR_NOT_SUPPORTED as i32)),
    }
}

/// Writes the memory to the disk and switches the computer off. This may return only once it is on again.
pub fn hibernate() -> io::Result<()> {
    if !can_hibernate() {
        return Err(io::Error::other("hibernation is switched off in Windows"));
    }
    suspend(true)
}

/// Shuts Windows down and starts it again. A program that has something unsaved is asked, and can hold it up.
pub fn restart() -> io::Result<()> {
    end_windows(EWX_REBOOT)
}

/// Shuts Windows down and switches the computer off. A program that has something unsaved is asked, and can hold it up.
///
/// This is a whole shutdown, not the "fast startup" one, after which most network cards do not listen for a wake-up
/// packet.
pub fn shut_down() -> io::Result<()> {
    end_windows(EWX_POWEROFF)
}

fn suspend(to_disk: bool) -> io::Result<()> {
    may_shut_down()?;
    // What is set to wake the computer, the network card above all, must go on doing so.
    const NOTHING_MAY_WAKE_IT: bool = false;
    // SAFETY: takes plain values.
    if unsafe { SetSuspendState(to_disk, false, NOTHING_MAY_WAKE_IT) } {
        Ok(())
    } else {
        Err(io::Error::last_os_error())
    }
}

fn screen_off() -> io::Result<()> {
    const OFF: isize = 2;
    // SAFETY: a message without pointers; it is not waited for.
    let ok = unsafe { PostMessageW(HWND_BROADCAST, WM_SYSCOMMAND, SC_MONITORPOWER as usize, OFF) };
    if ok == 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

fn end_windows(how: EXIT_WINDOWS_FLAGS) -> io::Result<()> {
    may_shut_down()?;
    let reason = SHTDN_REASON_MAJOR_OTHER | SHTDN_REASON_MINOR_OTHER | SHTDN_REASON_FLAG_PLANNED;
    // SAFETY: takes plain values.
    if unsafe { ExitWindowsEx(how, reason) } == 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

/// Everybody at a computer has the right to shut it down, but a program must take it up before Windows lets it.
fn may_shut_down() -> io::Result<()> {
    let name = wide("SeShutdownPrivilege");
    // SAFETY: every pointer is to a value that outlives its call; the token is owned, and so closed once, as soon as
    // it is known to be good.
    unsafe {
        let mut token: HANDLE = std::ptr::null_mut();
        if OpenProcessToken(
            GetCurrentProcess(),
            TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY,
            &mut token,
        ) == 0
        {
            return Err(io::Error::last_os_error());
        }
        let token = OwnedHandle::from_raw_handle(token);
        let mut id = LUID::default();
        if LookupPrivilegeValueW(std::ptr::null(), name.as_ptr(), &mut id) == 0 {
            return Err(io::Error::last_os_error());
        }
        let wanted = TOKEN_PRIVILEGES {
            PrivilegeCount: 1,
            Privileges: [LUID_AND_ATTRIBUTES {
                Luid: id,
                Attributes: SE_PRIVILEGE_ENABLED,
            }],
        };
        let done = AdjustTokenPrivileges(
            token.as_raw_handle(),
            0,
            &wanted,
            0,
            std::ptr::null_mut(),
            std::ptr::null_mut(),
        );
        // It succeeds also when the right was not given; only the error says so.
        let error = io::Error::last_os_error();
        if done == 0 || error.raw_os_error() != Some(ERROR_SUCCESS as i32) {
            return Err(error);
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_computer_sleeps_in_the_way_it_can() {
        // SAFETY: plain data, for which all zeros is a value.
        let none: SYSTEM_POWER_CAPABILITIES = unsafe { std::mem::zeroed() };
        assert_eq!(how_it_sleeps(&none), Sleep::Never);
        let desktop = SYSTEM_POWER_CAPABILITIES {
            SystemS3: true,
            ..none
        };
        assert_eq!(how_it_sleeps(&desktop), Sleep::Suspended);
        let laptop = SYSTEM_POWER_CAPABILITIES { AoAc: true, ..none };
        assert_eq!(how_it_sleeps(&laptop), Sleep::ScreenOff);
    }

    #[test]
    fn the_right_to_shut_down_can_be_taken_up() {
        may_shut_down().unwrap();
        // What it says depends on the computer; it must not fail on any.
        let _ = can_hibernate();
    }
}
