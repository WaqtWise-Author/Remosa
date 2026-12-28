//! What colour the taskbar is.

use crate::wide::wide;
use windows_sys::Win32::Foundation::ERROR_SUCCESS;
use windows_sys::Win32::System::Registry::{RegGetValueW, HKEY_CURRENT_USER, RRF_RT_REG_DWORD};

const KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize";

/// Whether the taskbar is light, so that icons on it have to be dark ("Windows mode" in Settings → Colors).
/// It is dark where Windows does not say, as it was before it could be chosen.
pub fn is_light() -> bool {
    light(number(KEY, "SystemUsesLightTheme"))
}

fn light(said: Option<u32>) -> bool {
    said.is_some_and(|value| value != 0)
}

fn number(key: &str, value: &str) -> Option<u32> {
    let (key, value) = (wide(key), wide(value));
    let mut data = 0u32;
    let mut size = size_of_val(&data) as u32;
    // SAFETY: valid zero-terminated strings, and room for one number of the size given.
    let status = unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_is_dark_unless_windows_says_that_it_is_light() {
        assert!(light(Some(1)));
        assert!(!light(Some(0)));
        assert!(!light(None));
        assert_eq!(number(KEY, "There is no such value"), None);
    }
}
