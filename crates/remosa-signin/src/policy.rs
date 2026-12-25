//! What the service will do, and when.

use remosa_platform::session::Scene;
use remosa_protocol::ClientMessage;

/// Whether a message may reach the sign-in page at all: what a keyboard and mouse can do, and nothing that starts a
/// program or touches the clipboard.
pub fn may_type(message: &ClientMessage) -> bool {
    match message {
        ClientMessage::MouseMove { .. }
        | ClientMessage::MouseButton { .. }
        | ClientMessage::Scroll { .. }
        | ClientMessage::KeyPress { .. }
        | ClientMessage::KeyRelease { .. }
        | ClientMessage::TextInput(_) => true,
        ClientMessage::MediaCmd(_)
        | ClientMessage::VolumeCmd(_)
        | ClientMessage::LockScreen
        | ClientMessage::LaunchAction(_)
        | ClientMessage::ClipboardGet
        | ClientMessage::ClipboardSet(_)
        | ClientMessage::NowPlayingQuery
        // What is pointed at is the picture, which never shows the sign-in page.
        | ClientMessage::ScreenPointer { .. }
        | ClientMessage::ScreenWatch { .. }
        | ClientMessage::ScreenStop
        | ClientMessage::ScreenAck { .. }
        | ClientMessage::FilesList { .. }
        | ClientMessage::FileOpen { .. }
        | ClientMessage::HostInfoQuery => false,
    }
}

/// The session whose sign-in page may be typed on now. There is none while somebody is using the computer: the only
/// page of the system's they could be looking at then is one that asks for an administrator's permission.
pub fn typing_session(scene: Scene) -> Option<u32> {
    match scene {
        Scene::NobodySignedIn(session) | Scene::Locked(session) => Some(session),
        Scene::InUse(_) | Scene::Nothing => None,
    }
}

/// Whether the service should serve phones itself: nobody has signed in, and no tray program is running (one can be,
/// for somebody who is signed in but not at this screen; the phone is connected to that one).
pub fn stands_in(scene: Scene, trays: usize) -> bool {
    matches!(scene, Scene::NobodySignedIn(_)) && trays == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use remosa_protocol::{MediaAction, MouseButtonKind, SystemAction, VolumeDirection};

    #[test]
    fn a_keyboard_and_a_mouse_and_nothing_else() {
        for yes in [
            ClientMessage::MouseMove { dx: 1, dy: 1 },
            ClientMessage::MouseButton {
                button: MouseButtonKind::Left,
                pressed: true,
            },
            ClientMessage::Scroll { delta: 1 },
            ClientMessage::KeyPress {
                keycode: 0x28,
                mods: 0,
            },
            ClientMessage::KeyRelease {
                keycode: 0x28,
                mods: 0,
            },
            ClientMessage::TextInput("1234".into()),
        ] {
            assert!(may_type(&yes), "{yes:?}");
        }
        for no in [
            // "Browser" would start a program as the system itself.
            ClientMessage::LaunchAction(SystemAction::Browser),
            ClientMessage::LaunchAction(SystemAction::TaskManager),
            ClientMessage::LaunchAction(SystemAction::CloseWindow),
            ClientMessage::LaunchAction(SystemAction::ShutDown),
            ClientMessage::FilesList {
                request: 0,
                offset: 0,
                path: String::new(),
            },
            ClientMessage::FileOpen {
                request: 0,
                path: "C:\\a".into(),
            },
            ClientMessage::LockScreen,
            ClientMessage::ClipboardGet,
            ClientMessage::ClipboardSet("x".into()),
            ClientMessage::MediaCmd(MediaAction::Next),
            ClientMessage::VolumeCmd(VolumeDirection::Up),
            ClientMessage::NowPlayingQuery,
            ClientMessage::HostInfoQuery,
        ] {
            assert!(!may_type(&no), "{no:?}");
        }
    }

    #[test]
    fn nothing_is_typed_while_somebody_is_using_the_computer() {
        assert_eq!(typing_session(Scene::Locked(1)), Some(1));
        assert_eq!(typing_session(Scene::NobodySignedIn(2)), Some(2));
        assert_eq!(typing_session(Scene::InUse(1)), None);
        assert_eq!(typing_session(Scene::Nothing), None);
    }

    #[test]
    fn the_service_stands_in_only_when_nobody_else_can() {
        assert!(stands_in(Scene::NobodySignedIn(1), 0));
        assert!(!stands_in(Scene::NobodySignedIn(1), 1));
        assert!(!stands_in(Scene::Locked(1), 0));
        assert!(!stands_in(Scene::InUse(1), 0));
        assert!(!stands_in(Scene::Nothing, 0));
    }
}
