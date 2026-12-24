//! Text the way Windows' own functions want it.

use std::ffi::OsStr;
use std::os::windows::ffi::OsStrExt;

/// UTF-16 with the terminating zero.
pub(crate) fn wide(text: impl AsRef<OsStr>) -> Vec<u16> {
    text.as_ref()
        .encode_wide()
        .chain(std::iter::once(0))
        .collect()
}

/// The text in a fixed-size buffer, up to its zero.
pub(crate) fn narrow(units: &[u16]) -> String {
    let end = units.iter().position(|&u| u == 0).unwrap_or(units.len());
    String::from_utf16_lossy(&units[..end])
}
