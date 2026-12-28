//! The icon in the system tray and its menu.
//!
//! The interface is small, and the Windows side of it sits behind it: a status line, "Pair a phone", the item
//! about updates, "Start with Windows" and "Quit". The rest of the program only knows [`run`].

use crate::icon::Style;
use std::sync::Arc;

mod windows;

/// What a choice in the menu asks for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Command {
    /// Show the page with the QR code.
    Pair,
    /// Turn starting at login on or off.
    ToggleAutostart,
    /// Look for a newer Remosa, or show the one that was found.
    Update,
    Quit,
}

/// What the tray shows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Menu {
    pub status: String,
    pub autostart: bool,
    /// The words for the menu item about updates: "Check for updates…", or "Update to 2.0.1…".
    pub update: String,
    /// The icon, or none to have nothing in the tray.
    pub icon: Option<Style>,
}

/// Called, from any thread, when the person chooses something.
pub type Commands = Arc<dyn Fn(Command) + Send + Sync>;

/// A hold on the running tray, for changing its menu or ending it, from any thread.
#[derive(Clone)]
pub struct Handle {
    update: Arc<dyn Fn(Menu) + Send + Sync>,
    stop: Arc<dyn Fn() + Send + Sync>,
}

impl Handle {
    fn new(
        update: impl Fn(Menu) + Send + Sync + 'static,
        stop: impl Fn() + Send + Sync + 'static,
    ) -> Self {
        Self {
            update: Arc::new(update),
            stop: Arc::new(stop),
        }
    }

    /// Changes what the menu shows.
    pub fn update(&self, menu: Menu) {
        (self.update)(menu);
    }

    /// Removes the icon and makes [`run`] finish.
    pub fn stop(&self) {
        (self.stop)();
    }
}

/// Shows the icon and runs until [`Handle::stop`] is called, which only the caller decides: choosing "Quit"
/// asks the caller through `commands`, and the caller shuts the server down first.
///
/// `ready` is given the [`Handle`] once the icon is up. If the icon cannot be made,
/// `unavailable` is told why and this still runs until stopped, with nothing to see: the program
/// then has to offer another way to reach it.
///
/// This takes over the calling thread, which must be the program's main thread, and ends the program when
/// stopped.
pub fn run(
    menu: Menu,
    commands: Commands,
    ready: impl FnOnce(Handle) + Send + 'static,
    unavailable: impl FnOnce(String) + Send + 'static,
) {
    windows::run(menu, commands, ready, unavailable);
}
