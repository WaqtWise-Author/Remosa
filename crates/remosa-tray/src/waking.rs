//! What may wake this computer over the network: the Wake button on the phone, and, unless an administrator has said
//! otherwise, any device that happens to look for this computer.

use crate::admin::{Asked, Asking};
use remosa_platform::power;

/// What this program is started with, as an administrator, to leave only the Wake button.
pub const ONLY_WAKE_BUTTON_FLAG: &str = "--only-wake-button";

/// What the page says about it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WakingView {
    pub state: State,
    /// Why the last try did not work.
    pub message: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum State {
    OnlyTheButton,
    /// Something else can wake it too.
    Others,
    Busy,
}

impl State {
    /// The page's word for it.
    pub fn name(self) -> &'static str {
        match self {
            State::OnlyTheButton => "button",
            State::Others => "others",
            State::Busy => "busy",
        }
    }
}

#[derive(Clone, Default)]
pub struct Waking(Asking);

impl Waking {
    pub fn view(&self) -> WakingView {
        describe(power::network_traffic_wakes_it(), self.0.now())
    }

    /// Leaves only the Wake button. Windows asks the person first, so this does not wait; see [`view`](Self::view).
    pub fn only_the_button(&self) {
        self.0.ask(ONLY_WAKE_BUTTON_FLAG, || {});
    }
}

fn describe(others: bool, asked: Asked) -> WakingView {
    let state = match (asked.busy, others) {
        (true, _) => State::Busy,
        (false, true) => State::Others,
        (false, false) => State::OnlyTheButton,
    };
    WakingView {
        state,
        // Once it is as it should be, an earlier failure is of no interest.
        message: asked.message.filter(|_| state == State::Others),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_page_is_told_what_is_true() {
        let state = |others, busy| {
            let asked = Asked {
                busy,
                message: None,
            };
            describe(others, asked).state
        };
        assert_eq!(state(true, false), State::Others);
        assert_eq!(state(false, false), State::OnlyTheButton);
        assert_eq!(state(true, true), State::Busy);
    }

    #[test]
    fn a_failure_is_said_until_it_is_put_right() {
        let failed = Asked {
            busy: false,
            message: Some("No.".into()),
        };
        assert_eq!(
            describe(true, failed.clone()).message.as_deref(),
            Some("No.")
        );
        assert_eq!(describe(false, failed).message, None);
    }
}
