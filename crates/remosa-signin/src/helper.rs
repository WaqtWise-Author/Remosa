//! The part that types: a program the service starts on the sign-in page, for as long as that page is there. It gets
//! what to type through a pipe that only the system can open, and ends when the pipe closes.

use crate::policy;
use crate::wire::Request;
use remosa_platform::{pipe, InputBackend};
use std::io;
use tracing::{info, warn};

/// Types what comes through the pipe called `name` until it closes.
pub fn run(name: &str, mut input: Box<dyn InputBackend>) -> io::Result<()> {
    let mut from = pipe::open(name, false)?;
    let mut typed = false;
    let mut complaint = String::new();
    loop {
        let message = match Request::read_blocking(&mut from) {
            Ok(Request::Input(message)) if policy::may_type(&message) => message,
            Ok(_) => continue,
            // The service has gone, or no longer needs this.
            Err(_) => return Ok(()),
        };
        match remosa_server::input::apply(input.as_mut(), &message) {
            Some(Err(error)) => {
                // Said once, not for every movement of a finger.
                let text = error.to_string();
                if text != complaint {
                    warn!("could not type on the sign-in page: {text}");
                    complaint = text;
                }
            }
            _ if !typed => {
                typed = true;
                info!("Windows took the first input for the sign-in page");
            }
            _ => {}
        }
    }
}
