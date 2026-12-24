//! Hearing that the computer goes to sleep, and choosing what may wake it.

use crate::folders;
use crate::wide::{narrow, wide};
use std::ffi::c_void;
use std::io;
use std::os::windows::process::CommandExt;
use std::process::{Command, Stdio};
use windows_sys::Win32::Foundation::ERROR_SUCCESS;
use windows_sys::Win32::System::Power::{
    PowerRegisterSuspendResumeNotification, PowerUnregisterSuspendResumeNotification,
    DEVICE_NOTIFY_SUBSCRIBE_PARAMETERS, HPOWERNOTIFY,
};
use windows_sys::Win32::System::Registry::{
    RegCloseKey, RegEnumKeyExW, RegGetValueW, RegOpenKeyExW, HKEY, HKEY_LOCAL_MACHINE,
    KEY_ENUMERATE_SUB_KEYS, RRF_RT_REG_DWORD, RRF_RT_REG_SZ,
};
use windows_sys::Win32::System::Threading::CREATE_NO_WINDOW;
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

/// Where Windows keeps the settings of the network cards, one key each.
const CARDS: &str =
    r"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}";

/// Whether something other than a wake-up packet, such as another device looking for this computer, can wake it
/// through one of its network cards, although a wake-up packet could do it alone.
pub fn network_traffic_wakes_it() -> bool {
    /// `NCF_PHYSICAL`: a card, not a program that acts as one.
    const PHYSICAL: u32 = 0x4;
    cards().iter().any(|card| {
        number(card, "Characteristics").is_some_and(|flags| flags & PHYSICAL != 0)
            && text(card, "*WakeOnMagicPacket").as_deref() == Some("1")
            && text(card, "*WakeOnPattern").as_deref() == Some("1")
    })
}

fn cards() -> Vec<String> {
    let mut found = Vec::new();
    let path = wide(CARDS);
    let mut key: HKEY = std::ptr::null_mut();
    // SAFETY: valid zero-terminated strings and buffers of the lengths given; the key is closed once.
    unsafe {
        if RegOpenKeyExW(
            HKEY_LOCAL_MACHINE,
            path.as_ptr(),
            0,
            KEY_ENUMERATE_SUB_KEYS,
            &mut key,
        ) != ERROR_SUCCESS
        {
            return found;
        }
        for index in 0.. {
            let mut name = [0u16; 256];
            let mut length = name.len() as u32;
            let status = RegEnumKeyExW(
                key,
                index,
                name.as_mut_ptr(),
                &mut length,
                std::ptr::null(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            );
            if status != ERROR_SUCCESS {
                break;
            }
            found.push(format!("{CARDS}\\{}", narrow(&name)));
        }
        RegCloseKey(key);
    }
    found
}

fn text(key: &str, value: &str) -> Option<String> {
    let (key, value) = (wide(key), wide(value));
    let mut data = [0u16; 64];
    let mut size = size_of_val(&data) as u32;
    // SAFETY: valid zero-terminated strings, and a buffer of the size given, in bytes.
    let status = unsafe {
        RegGetValueW(
            HKEY_LOCAL_MACHINE,
            key.as_ptr(),
            value.as_ptr(),
            RRF_RT_REG_SZ,
            std::ptr::null_mut(),
            data.as_mut_ptr().cast(),
            &mut size,
        )
    };
    (status == ERROR_SUCCESS).then(|| narrow(&data))
}

fn number(key: &str, value: &str) -> Option<u32> {
    let (key, value) = (wide(key), wide(value));
    let mut data = 0u32;
    let mut size = size_of_val(&data) as u32;
    // SAFETY: as above, with room for one number.
    let status = unsafe {
        RegGetValueW(
            HKEY_LOCAL_MACHINE,
            key.as_ptr(),
            value.as_ptr(),
            RRF_RT_REG_DWORD,
            std::ptr::null_mut(),
            std::ptr::from_mut(&mut data).cast(),
            &mut size,
        )
    };
    (status == ERROR_SUCCESS).then_some(data)
}

/// Has the network cards wake the computer for a wake-up packet and for nothing else. A card that does not know such
/// packets is left as it is.
const ONLY_WAKE_UP_PACKETS: &str = "$ErrorActionPreference = 'Stop'; \
    Get-NetAdapter -Physical | ForEach-Object { \
      $card = $_ | Get-NetAdapterPowerManagement -ErrorAction SilentlyContinue; \
      if ($card -and $card.WakeOnMagicPacket -ne 'Unsupported' -and $card.WakeOnPattern -eq 'Enabled') { \
        $_ | Set-NetAdapterPowerManagement -WakeOnMagicPacket Enabled -WakeOnPattern Disabled } }";

/// See [`ONLY_WAKE_UP_PACKETS`]. It needs an administrator, and interrupts the network for a few seconds.
pub fn only_wake_up_packets() -> Result<(), String> {
    let powershell = folders::system()
        .map_err(|error| format!("cannot find Windows' own programs: {error}"))?
        .join(r"WindowsPowerShell\v1.0\powershell.exe");
    let output = Command::new(powershell)
        .args([
            "-NoProfile",
            "-NonInteractive",
            "-Command",
            ONLY_WAKE_UP_PACKETS,
        ])
        .stdin(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map_err(|error| format!("cannot start PowerShell: {error}"))?;
    if output.status.success() {
        return Ok(());
    }
    let said = String::from_utf8_lossy(&output.stderr);
    let first = said.lines().map(str::trim).find(|line| !line.is_empty());
    Err(first.unwrap_or("Windows did not say why").to_owned())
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

    #[test]
    fn the_network_cards_can_be_looked_at() {
        // What it finds depends on the computer; it must not fail on any.
        let _ = network_traffic_wakes_it();
    }
}
