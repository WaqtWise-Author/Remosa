//! Windows integration for the Remosa desktop server.
//!
//! Everything that talks to Windows itself lives behind the small interfaces in this crate, so the
//! server is plain networking code that can be tested without a desktop:
//!
//! * [`InputBackend`]: inject mouse, keyboard, media and system actions.
//! * [`clipboard`]: read and write the text clipboard.
//! * [`screen`]: read what the monitors show.
//! * [`files`]: look through the folders and open files.
//! * [`power`]: hear that the computer goes to sleep.
//! * [`netif`]: enumerate local IPv4 networks for discovery.
//! * [`paths`]: where per-user configuration lives.
//! * [`autostart`]: starting at login.
//! * [`taskbar`]: what colour the taskbar is.
//! * [`session`], [`pipe`], [`elevate`], [`folders`]: what the sign-in screen service needs of Windows.

#[cfg(not(windows))]
compile_error!(
    "Remosa's desktop side is for Windows only: build it on Windows, or for a Windows target such as \
     x86_64-pc-windows-msvc"
);

pub mod autostart;
pub mod backend;
pub mod clipboard;
pub mod elevate;
pub mod ending;
pub mod files;
pub mod folders;
mod keymap;
pub mod netif;
mod os;
pub mod paths;
pub mod pipe;
pub mod power;
pub mod screen;
pub mod session;
pub mod taskbar;
mod wide;

pub use backend::{InputBackend, InputCall, PlatformError, RecordingBackend, Result};

/// Creates the backend that types and moves the pointer on this computer.
pub fn create_input_backend() -> Box<dyn InputBackend> {
    Box::new(os::windows::WindowsInput::new())
}

/// Creates the backend that types on the page where the PIN or password goes, and nowhere else: while any other
/// screen is showing it refuses. Windows lets only a program running as the system itself use it.
pub fn create_sign_in_backend() -> Box<dyn InputBackend> {
    Box::new(os::windows::WindowsInput::for_sign_in_page())
}
