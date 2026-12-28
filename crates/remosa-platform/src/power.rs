//! Hearing that the computer goes to sleep.

use std::ffi::c_void;
use std::io;
use windows_sys::Win32::Foundation::ERROR_SUCCESS;
use windows_sys::Win32::System::Power::{
    PowerRegisterSuspendResumeNotification, PowerUnregisterSuspendResumeNotification,
    DEVICE_NOTIFY_SUBSCRIBE_PARAMETERS, HPOWERNOTIFY,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    DEVICE_NOTIFY_CALLBACK, PBT_APMRESUMEAUTOMATIC, PBT_APMRESUMESUSPEND, PBT_APMSUSPEND,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Power {
    /// The computer is about to sleep. Windows waits a moment (two seconds at most) for who wants to know.
    Sleeping,
    /// It is awake again.
    Awake,
}

type Told = Box<dyn Fn(Power) + Send + Sync>;

/// While this lives, [`watch`]'s function is called.
pub struct Watch {
    handle: *mut c_void,
    /// What Windows' function gets a pointer to.
    _told: Box<Told>,
}

// SAFETY: the handle is only used to end the watching, which any thread may do.
unsafe impl Send for Watch {}

impl Drop for Watch {
    fn drop(&mut self) {
        // SAFETY: the handle came from the matching function and is given back once. Nothing is called after this
        // returns, so what the calls need may go.
        unsafe { PowerUnregisterSuspendResumeNotification(self.handle as HPOWERNOTIFY) };
    }
}

/// Calls `told`, from a thread of Windows' own, when the computer goes to sleep and when it is back.
pub fn watch(told: impl Fn(Power) + Send + Sync + 'static) -> io::Result<Watch> {
    let told: Box<Told> = Box::new(Box::new(told));
    let parameters = DEVICE_NOTIFY_SUBSCRIBE_PARAMETERS {
        Callback: Some(on_power),
        Context: std::ptr::from_ref::<Told>(&told).cast_mut().cast(),
    };
    let mut handle = std::ptr::null_mut();
    // SAFETY: the parameters are read during the call; the function and its context live as long as the watch.
    let status = unsafe {
        PowerRegisterSuspendResumeNotification(
            DEVICE_NOTIFY_CALLBACK,
            std::ptr::from_ref(&parameters).cast_mut().cast(),
            &mut handle,
        )
    };
    if status != ERROR_SUCCESS {
        return Err(io::Error::from_raw_os_error(status as i32));
    }
    Ok(Watch {
        handle,
        _told: told,
    })
}

unsafe extern "system" fn on_power(context: *const c_void, event: u32, _: *const c_void) -> u32 {
    if let Some(power) = meaning(event) {
        // SAFETY: `context` is what `watch` gave, which lives until the watching has ended.
        let told = unsafe { &*context.cast::<Told>() };
        // Nothing may unwind into Windows.
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| told(power)));
    }
    ERROR_SUCCESS
}

fn meaning(event: u32) -> Option<Power> {
    match event {
        PBT_APMSUSPEND => Some(Power::Sleeping),
        PBT_APMRESUMEAUTOMATIC | PBT_APMRESUMESUSPEND => Some(Power::Awake),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn going_to_sleep_and_coming_back_are_told_apart_from_the_rest() {
        assert_eq!(meaning(PBT_APMSUSPEND), Some(Power::Sleeping));
        assert_eq!(meaning(PBT_APMRESUMEAUTOMATIC), Some(Power::Awake));
        assert_eq!(meaning(PBT_APMRESUMESUSPEND), Some(Power::Awake));
        // The battery, or a setting, has changed.
        assert_eq!(meaning(0x000A), None);
        assert_eq!(meaning(0x8013), None);
    }

    #[test]
    fn what_windows_calls_reaches_the_function() {
        let heard = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
        let told: Told = {
            let heard = heard.clone();
            Box::new(move |power| heard.lock().unwrap().push(power))
        };
        for event in [PBT_APMSUSPEND, 0x000A, PBT_APMRESUMEAUTOMATIC] {
            // SAFETY: the context is what `watch` would give, and outlives the call.
            let answer =
                unsafe { on_power(std::ptr::from_ref(&told).cast(), event, std::ptr::null()) };
            assert_eq!(answer, ERROR_SUCCESS);
        }
        assert_eq!(*heard.lock().unwrap(), [Power::Sleeping, Power::Awake]);
    }
}
