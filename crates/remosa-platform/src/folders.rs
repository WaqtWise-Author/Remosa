//! Folders that only an administrator can write to. Windows is asked where they are: the environment, which any
//! program of the person's can change, is not to be believed by something that runs with more rights than they have.

use crate::wide::narrow;
use std::io;
use std::path::PathBuf;
use windows_sys::core::GUID;
use windows_sys::Win32::System::Com::CoTaskMemFree;
use windows_sys::Win32::System::SystemInformation::GetSystemDirectoryW;
use windows_sys::Win32::UI::Shell::{FOLDERID_ProgramFiles, SHGetKnownFolderPath};

/// `C:\Program Files`.
pub fn program_files() -> io::Result<PathBuf> {
    known(&FOLDERID_ProgramFiles)
}

/// One of the folders that Windows has a number for.
pub(crate) fn known(id: &GUID) -> io::Result<PathBuf> {
    let mut text = std::ptr::null_mut();
    // SAFETY: `text` is a valid out pointer; what comes back is a zero-terminated string that is freed exactly once,
    // whether or not the call worked, as its documentation asks.
    unsafe {
        let status = SHGetKnownFolderPath(id, 0, std::ptr::null_mut(), &mut text);
        let path = (status >= 0 && !text.is_null()).then(|| {
            let length = (0..).take_while(|&i| *text.add(i) != 0).count();
            PathBuf::from(String::from_utf16_lossy(std::slice::from_raw_parts(
                text, length,
            )))
        });
        CoTaskMemFree(text.cast());
        path.ok_or_else(|| io::Error::from_raw_os_error(status))
    }
}

/// `C:\Windows\System32`.
pub fn system() -> io::Result<PathBuf> {
    let mut text = [0u16; 512];
    // SAFETY: `text` is a writable buffer of the length given.
    let length = unsafe { GetSystemDirectoryW(text.as_mut_ptr(), text.len() as u32) } as usize;
    if length == 0 || length >= text.len() {
        return Err(io::Error::last_os_error());
    }
    Ok(PathBuf::from(narrow(&text)))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn windows_says_where_its_folders_are() {
        assert!(program_files().unwrap().is_dir());
        assert!(system().unwrap().join("kernel32.dll").is_file());
    }
}
