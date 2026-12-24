//! Remosa on Windows' sign-in screen.
//!
//! The page where the PIN or password goes belongs to the system: Windows drops what an ordinary program types
//! there, and before anybody has signed in there is no ordinary program at all. So a small service, which an
//! administrator installs once, does it:
//!
//! * While somebody is signed in and the computer is **locked**, the tray program keeps its connection to the phone
//!   as always, and hands what the phone types to the service over a pipe ([`client`]).
//! * While **nobody has signed in** (the computer has just started), the service serves the phone itself
//!   ([`keeper`]), with the identity and the list of paired phones that the tray program gave it earlier
//!   ([`store`]). It never pairs a new phone.
//!
//! A service has no screen, so the typing itself is done by a helper it starts on the sign-in page ([`helper`]).
//!
//! The service runs as the system, and any program on the computer can talk to it, so what it will do is kept
//! small ([`policy`]): keys, text and the mouse, only on the sign-in page, and only while the computer is locked or
//! nobody has signed in. In particular it does not type into the prompts that ask for an administrator's
//! permission; if it did, any program could say yes to its own request.

pub mod client;
pub mod helper;
pub mod install;
pub mod keeper;
mod messages;
pub mod policy;
pub mod service;
pub mod store;
pub mod wire;

/// The pipe the service listens on.
pub const PIPE: &str = r"\\.\pipe\RemosaSignIn";
