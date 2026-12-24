//! Closing the window that is in use, the way its own × does.

use crate::backend::{PlatformError, Result};
use crate::session;
use crate::wide::narrow;
use windows_sys::Win32::Foundation::{GetLastError, HWND, LPARAM};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    EnumWindows, GetAncestor, GetClassNameW, GetForegroundWindow, IsWindowVisible, PostMessageW,
    GA_ROOT, SC_CLOSE, WM_SYSCOMMAND,
};

/// The video players the Media page is for: MPC-HC, which comes with K-Lite, and its sibling MPC-BE.
const PLAYERS: [&str; 2] = ["MediaPlayerClassicW", "MPC-BE"];

/// The desktop, the taskbars and the lock screen's picture. Closing one of the first asks whether to shut down.
const NOT_WINDOWS: [&str; 6] = [
    "Progman",
    "WorkerW",
    "Shell_TrayWnd",
    "Shell_SecondaryTrayWnd",
    "NotifyIconOverflowWindow",
    "LockScreenBackstopFrame",
];

/// Which window is to be closed, by their classes: the player if it is open, wherever it is, else the one in front.
fn choose<W: Copy>(open: &[(W, String)], front: Option<(W, String)>) -> Option<W> {
    let player = open
        .iter()
        .find(|(_, class)| PLAYERS.contains(&class.as_str()));
    player.map(|(window, _)| *window).or_else(|| {
        front
            .filter(|(_, class)| !NOT_WINDOWS.contains(&class.as_str()))
            .map(|(window, _)| window)
    })
}

pub(super) fn front() -> Result<()> {
    if session::scene().is_locked() {
        return Err(PlatformError::SecureDesktop);
    }
    let mut open: Vec<(HWND, String)> = Vec::new();
    // SAFETY: the function given is called only during the call, with the pointer to `open`, which outlives it. A
    // window that has gone meanwhile is an error that Windows reports, not harm.
    unsafe {
        EnumWindows(Some(collect), std::ptr::from_mut(&mut open) as LPARAM);
        let front = GetAncestor(GetForegroundWindow(), GA_ROOT);
        let front = (!front.is_null()).then(|| (front, class_of(front)));
        // Nothing is open: there is nothing to do.
        let Some(window) = choose(&open, front) else {
            return Ok(());
        };
        if PostMessageW(window, WM_SYSCOMMAND, SC_CLOSE as usize, 0) == 0 {
            return Err(PlatformError::Os(format!(
                "the window could not be closed (error {})",
                GetLastError()
            )));
        }
    }
    Ok(())
}

unsafe extern "system" fn collect(window: HWND, open: LPARAM) -> i32 {
    // SAFETY: `open` is the pointer that `front` gave, to a list nobody else uses during the call.
    unsafe {
        if IsWindowVisible(window) != 0 {
            let open = &mut *(open as *mut Vec<(HWND, String)>);
            open.push((window, class_of(window)));
        }
    }
    1
}

fn class_of(window: HWND) -> String {
    let mut name = [0u16; 256];
    // SAFETY: a writable buffer of the length given.
    unsafe { GetClassNameW(window, name.as_mut_ptr(), name.len() as i32) };
    narrow(&name)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn window(id: u8, class: &str) -> (u8, String) {
        (id, class.to_owned())
    }

    #[test]
    fn the_player_is_closed_before_the_window_in_front() {
        let open = [
            window(1, "Chrome_WidgetWin_1"),
            window(2, "MediaPlayerClassicW"),
        ];
        assert_eq!(choose(&open, Some(open[0].clone())), Some(2));
    }

    #[test]
    fn without_a_player_it_is_the_window_in_front() {
        let open = [window(1, "Notepad"), window(2, "CabinetWClass")];
        assert_eq!(choose(&open, Some(open[1].clone())), Some(2));
        assert_eq!(choose(&open, None), None);
    }

    #[test]
    fn the_desktop_and_the_taskbar_are_never_closed() {
        for class in NOT_WINDOWS {
            assert_eq!(choose(&[], Some(window(1, class))), None, "{class}");
        }
    }
}
