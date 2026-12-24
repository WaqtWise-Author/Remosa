//! Things that only an administrator may do. Windows asks the person, so they take as long as the answer does, and
//! the page watches how it goes.

use remosa_platform::elevate::{self, Outcome};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// How long after it is done the page is told, which is about how long it takes for what is true then to be seen.
const SETTLE: Duration = Duration::from_millis(700);

/// What the person last asked for on the page.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Asked {
    /// Windows is asking them, or it is being done.
    pub busy: bool,
    /// Why it did not happen.
    pub message: Option<String>,
}

/// One thing that can be asked for, once at a time.
#[derive(Clone, Default)]
pub struct Asking(Arc<Mutex<Asked>>);

impl Asking {
    pub fn now(&self) -> Asked {
        self.0.lock().unwrap().clone()
    }

    /// Runs this program with `flag` as an administrator, and then `then`. It does not wait.
    pub fn ask(&self, flag: &'static str, then: impl FnOnce() + Send + 'static) {
        {
            let mut asked = self.0.lock().unwrap();
            if asked.busy {
                return;
            }
            *asked = Asked {
                busy: true,
                message: None,
            };
        }
        let asked = Arc::clone(&self.0);
        std::thread::spawn(move || {
            let message = match elevate::run_self(flag) {
                Ok(Outcome::Ended(0)) => None,
                // It has said why itself.
                Ok(Outcome::Ended(_)) => Some("The last try did not work.".to_owned()),
                Ok(Outcome::Declined) => {
                    Some("An administrator has to allow it, and Windows was told no.".to_owned())
                }
                Err(error) => Some(format!("Windows could not start it: {error}.")),
            };
            then();
            std::thread::sleep(SETTLE);
            *asked.lock().unwrap() = Asked {
                busy: false,
                message,
            };
        });
    }
}
