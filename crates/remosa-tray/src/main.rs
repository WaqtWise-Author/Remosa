//! Remosa for the desktop: the server, with a tray icon, a QR code to pair with, and starting at login.
//!
//! It is the same server as `remosa-server` (which stays for people who like a console), made for double-clicking:
//! there is no window, only the icon, and the page with the QR code opens when it is needed.

// A program with no console: a console window beside the tray icon would be a mistake.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod admin;
mod app;
mod fatal;
mod icon;
mod instance;
mod logging;
mod panel;
mod signin;
mod status;
mod tray;
mod waking;

use clap::Parser;
use std::process::ExitCode;

fn main() -> ExitCode {
    let cli = app::Cli::parse();
    // The parts that have to do with the sign-in screen run where nobody could answer a message box.
    if let Some(code) = signin::run(&cli) {
        return code;
    }
    fatal::report_panics();
    match app::run(cli) {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            fatal::show(&message);
            ExitCode::FAILURE
        }
    }
}
