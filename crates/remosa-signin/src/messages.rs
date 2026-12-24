//! An input backend that turns what it is asked to do back into the message it came from, for passing it on.

use remosa_platform::{InputBackend, Result};
use remosa_protocol::{
    ClientMessage, MediaAction, MouseButtonKind, PointerAction, SystemAction, VolumeDirection,
};

pub(crate) struct Messages<F> {
    pub name: &'static str,
    pub to: F,
}

impl<F: FnMut(ClientMessage) -> Result<()> + Send> InputBackend for Messages<F> {
    fn name(&self) -> &'static str {
        self.name
    }
    fn mouse_move(&mut self, dx: i16, dy: i16) -> Result<()> {
        (self.to)(ClientMessage::MouseMove { dx, dy })
    }
    fn pointer_to(&mut self, monitor: u8, x: u16, y: u16) -> Result<()> {
        (self.to)(ClientMessage::ScreenPointer {
            monitor,
            x,
            y,
            action: PointerAction::Move,
        })
    }
    fn mouse_button(&mut self, button: MouseButtonKind, pressed: bool) -> Result<()> {
        (self.to)(ClientMessage::MouseButton { button, pressed })
    }
    fn scroll(&mut self, delta: i16) -> Result<()> {
        (self.to)(ClientMessage::Scroll { delta })
    }
    fn key(&mut self, keycode: u16, mods: u8, pressed: bool) -> Result<()> {
        (self.to)(if pressed {
            ClientMessage::KeyPress { keycode, mods }
        } else {
            ClientMessage::KeyRelease { keycode, mods }
        })
    }
    fn text(&mut self, text: &str) -> Result<()> {
        (self.to)(ClientMessage::TextInput(text.to_owned()))
    }
    fn media(&mut self, action: MediaAction) -> Result<()> {
        (self.to)(ClientMessage::MediaCmd(action))
    }
    fn volume(&mut self, direction: VolumeDirection) -> Result<()> {
        (self.to)(ClientMessage::VolumeCmd(direction))
    }
    fn launch(&mut self, action: SystemAction) -> Result<()> {
        (self.to)(ClientMessage::LaunchAction(action))
    }
    fn lock_screen(&mut self) -> Result<()> {
        (self.to)(ClientMessage::LockScreen)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::{Arc, Mutex};

    #[test]
    fn every_message_comes_out_as_it_went_in() {
        let sent = [
            ClientMessage::MouseMove { dx: -3, dy: 4 },
            ClientMessage::ScreenPointer {
                monitor: 1,
                x: 2,
                y: 3,
                action: PointerAction::Move,
            },
            ClientMessage::MouseButton {
                button: MouseButtonKind::Right,
                pressed: true,
            },
            ClientMessage::Scroll { delta: -1 },
            ClientMessage::KeyPress {
                keycode: 6,
                mods: 1,
            },
            ClientMessage::KeyRelease {
                keycode: 6,
                mods: 1,
            },
            ClientMessage::TextInput("héllo".into()),
            ClientMessage::MediaCmd(MediaAction::Next),
            ClientMessage::VolumeCmd(VolumeDirection::Mute),
            ClientMessage::LockScreen,
            ClientMessage::LaunchAction(SystemAction::Screenshot),
        ];
        let seen = Arc::new(Mutex::new(Vec::new()));
        let mut backend = Messages {
            name: "test",
            to: {
                let seen = Arc::clone(&seen);
                move |message| {
                    seen.lock().unwrap().push(message);
                    Ok(())
                }
            },
        };
        for message in &sent {
            remosa_server::input::apply(&mut backend, message)
                .expect("input")
                .unwrap();
        }
        assert_eq!(*seen.lock().unwrap(), sent);
    }
}
