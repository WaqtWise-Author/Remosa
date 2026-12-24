//! Which of Windows' desktops takes input right now, and whether this program may type on it.
//!
//! Windows keeps several "desktops" side by side and shows one. The person's programs are on `Default`; the page
//! where the PIN or password goes, and the prompts that ask for an administrator, are on `Winlogon`, which only the
//! system itself may open. (The lock screen's picture, before that page, is an ordinary program on `Default`.)
//! `SendInput` works from a thread that is attached to the desktop being shown, and only from there.

use crate::backend::{PlatformError, Result};
use crate::wide::narrow;
use std::cell::RefCell;
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::{GetLastError, ERROR_ACCESS_DENIED};
use windows_sys::Win32::System::StationsAndDesktops::{
    CloseDesktop, GetUserObjectInformationW, OpenInputDesktop, SetThreadDesktop, HDESK, UOI_NAME,
};

/// The desktop with the page where the PIN or password goes.
const SIGN_IN_DESKTOP: &str = "Winlogon";

/// Every right there is on a desktop.
const ALL_ACCESS: u32 = 0x1FF;

/// How long what was found is relied on. Input comes hundreds of times a second and the desktop changes a few times
/// a day, but a key sent to the one that is no longer shown is lost without a word.
const LOOK_AGAIN: Duration = Duration::from_millis(100);

/// Where a backend may type.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Reach {
    /// Wherever Windows lets this program: the desktop of the person it runs for.
    MyDesktop,
    /// The page where the PIN or password goes, and nowhere else.
    SignInPage,
}

/// What came of looking.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Found {
    /// This thread is attached to the desktop with this name, and it is the one showing.
    Attached(String),
    /// The one showing is not for this program.
    Refused,
    /// Windows would not say. What is sent may still arrive.
    Unknown,
}

/// Whether a backend with this reach may type on what was found.
fn decide(reach: Reach, found: &Found) -> Result<()> {
    match (reach, found) {
        (Reach::MyDesktop, Found::Refused) => Err(PlatformError::SecureDesktop),
        (Reach::MyDesktop, _) => Ok(()),
        (Reach::SignInPage, Found::Attached(name))
            if name.eq_ignore_ascii_case(SIGN_IN_DESKTOP) =>
        {
            Ok(())
        }
        (Reach::SignInPage, _) => Err(PlatformError::Os(
            "the sign-in page is not what Windows is showing".to_owned(),
        )),
    }
}

struct Thread {
    /// The desktop this thread was attached to, which has to stay open for as long as it is.
    desktop: HDESK,
    found: Found,
    looked: Instant,
}

thread_local! {
    static THREAD: RefCell<Option<Thread>> = const { RefCell::new(None) };
}

/// Makes sure the calling thread is attached to the desktop that is showing, looking again now and then.
pub(super) fn attach(reach: Reach) -> Result<()> {
    let known = THREAD.with_borrow(|thread| {
        thread
            .as_ref()
            .filter(|thread| thread.looked.elapsed() < LOOK_AGAIN)
            .map(|thread| decide(reach, &thread.found))
    });
    known.unwrap_or_else(|| attach_anew(reach))
}

/// [`attach`], looking now whatever was found before.
pub(super) fn attach_anew(reach: Reach) -> Result<()> {
    THREAD.with_borrow_mut(|thread| {
        let before = thread.take();
        let now = look(before);
        let answer = decide(reach, &now.found);
        *thread = Some(now);
        answer
    })
}

fn look(before: Option<Thread>) -> Thread {
    let (held, held_name) = match before {
        Some(Thread {
            desktop,
            found: Found::Attached(name),
            ..
        }) => (desktop, Some(name)),
        Some(Thread { desktop, .. }) => (desktop, None),
        None => (std::ptr::null_mut(), None),
    };
    let result = |desktop, found| Thread {
        desktop,
        found,
        looked: Instant::now(),
    };

    // SAFETY: plain calls with valid arguments. A handle is closed once: the new one when it is not needed, the old
    // one after the thread has left its desktop (Windows refuses to close one that a thread is attached to).
    unsafe {
        let showing = OpenInputDesktop(0, 0, ALL_ACCESS);
        if showing.is_null() {
            let found = if GetLastError() == ERROR_ACCESS_DENIED {
                Found::Refused
            } else {
                Found::Unknown
            };
            return result(held, found);
        }
        let name = name_of(showing);
        if held_name.is_some() && held_name == name {
            CloseDesktop(showing);
            return result(held, Found::Attached(name.unwrap_or_default()));
        }
        if SetThreadDesktop(showing) == 0 {
            CloseDesktop(showing);
            return result(held, Found::Unknown);
        }
        if !held.is_null() {
            CloseDesktop(held);
        }
        result(showing, name.map_or(Found::Unknown, Found::Attached))
    }
}

fn name_of(desktop: HDESK) -> Option<String> {
    let mut name = [0u16; 128];
    let mut needed = 0u32;
    // SAFETY: `name` is a writable buffer of the size given, in bytes.
    let ok = unsafe {
        GetUserObjectInformationW(
            desktop,
            UOI_NAME,
            name.as_mut_ptr().cast(),
            size_of_val(&name) as u32,
            &mut needed,
        )
    };
    (ok != 0).then(|| narrow(&name))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attached(name: &str) -> Found {
        Found::Attached(name.to_owned())
    }

    #[test]
    fn a_program_types_on_its_own_desktop_and_says_when_it_may_not() {
        assert!(decide(Reach::MyDesktop, &attached("Default")).is_ok());
        assert!(decide(Reach::MyDesktop, &Found::Unknown).is_ok());
        assert!(matches!(
            decide(Reach::MyDesktop, &Found::Refused),
            Err(PlatformError::SecureDesktop)
        ));
    }

    #[test]
    fn the_sign_in_backend_types_on_the_sign_in_page_only() {
        assert!(decide(Reach::SignInPage, &attached("Winlogon")).is_ok());
        for elsewhere in [
            attached("Default"),
            attached("Screen-saver"),
            attached(""),
            Found::Refused,
            Found::Unknown,
        ] {
            assert!(
                decide(Reach::SignInPage, &elsewhere).is_err(),
                "{elsewhere:?}"
            );
        }
    }

    #[test]
    fn looking_again_and_again_keeps_the_answer() {
        let first = attach_anew(Reach::MyDesktop).is_ok();
        for _ in 0..50 {
            assert_eq!(attach_anew(Reach::MyDesktop).is_ok(), first);
        }
        assert_eq!(attach(Reach::MyDesktop).is_ok(), first);
    }
}
