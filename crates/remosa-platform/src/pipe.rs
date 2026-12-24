//! Named pipes between Remosa's programs on this computer: who may open one, and who is at the other end.

use crate::wide::wide;
use std::fs::{File, OpenOptions};
use std::io;
use std::os::windows::fs::OpenOptionsExt;
use std::os::windows::io::{AsRawHandle, BorrowedHandle};
use windows_sys::Win32::Foundation::LocalFree;
use windows_sys::Win32::Security::Authorization::{
    ConvertStringSecurityDescriptorToSecurityDescriptorW, SDDL_REVISION_1,
};
use windows_sys::Win32::Security::{PSECURITY_DESCRIPTOR, SECURITY_ATTRIBUTES};
use windows_sys::Win32::Storage::FileSystem::{FILE_FLAG_OVERLAPPED, SECURITY_IDENTIFICATION};
use windows_sys::Win32::System::Pipes::{GetNamedPipeClientProcessId, GetNamedPipeServerProcessId};

/// Reading and writing, and deliberately not the right to make another pipe with the same name (which "generic
/// write" would include): a program that could do that would be handed what other people type.
const READ_WRITE: u32 = 0x0012_019B;

/// Who may open a pipe, as Windows' security functions take it.
pub struct Access {
    descriptor: PSECURITY_DESCRIPTOR,
}

// SAFETY: the descriptor is written once, when it is made, and only read after that.
unsafe impl Send for Access {}
// SAFETY: as above.
unsafe impl Sync for Access {}

impl Access {
    /// The system itself and nobody else.
    pub fn system_only() -> io::Result<Self> {
        Self::from_sddl("D:P(A;;GA;;;SY)")
    }

    /// The system, administrators, and whoever is signed in to this computer.
    pub fn signed_in_people() -> io::Result<Self> {
        Self::from_sddl(&format!(
            "D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;{READ_WRITE:#x};;;IU)"
        ))
    }

    fn from_sddl(sddl: &str) -> io::Result<Self> {
        let text = wide(sddl);
        let mut descriptor: PSECURITY_DESCRIPTOR = std::ptr::null_mut();
        // SAFETY: `text` is zero-terminated and `descriptor` a valid out pointer; its size is not wanted.
        let ok = unsafe {
            ConvertStringSecurityDescriptorToSecurityDescriptorW(
                text.as_ptr(),
                SDDL_REVISION_1,
                &mut descriptor,
                std::ptr::null_mut(),
            )
        };
        if ok == 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(Self { descriptor })
    }

    /// Calls `make` with the `SECURITY_ATTRIBUTES` to create a pipe with. They are good for that call only.
    pub fn with_attributes<T>(&self, make: impl FnOnce(*mut std::ffi::c_void) -> T) -> T {
        let mut attributes = SECURITY_ATTRIBUTES {
            nLength: size_of::<SECURITY_ATTRIBUTES>() as u32,
            lpSecurityDescriptor: self.descriptor,
            bInheritHandle: 0,
        };
        make((&raw mut attributes).cast())
    }
}

impl Drop for Access {
    fn drop(&mut self) {
        // SAFETY: allocated by the conversion with `LocalAlloc`, and freed once.
        unsafe { LocalFree(self.descriptor) };
    }
}

/// Opens the pipe called `name`. `overlapped` is for a handle that is used with asynchronous code.
///
/// Whoever is at the other end may learn who this program runs as, but not act in its name.
pub fn open(name: &str, overlapped: bool) -> io::Result<File> {
    OpenOptions::new()
        .access_mode(READ_WRITE)
        .share_mode(0)
        .custom_flags(if overlapped { FILE_FLAG_OVERLAPPED } else { 0 })
        .security_qos_flags(SECURITY_IDENTIFICATION)
        .open(name)
}

/// The process that made the pipe that `client` is an open end of.
pub fn server_process(client: BorrowedHandle<'_>) -> io::Result<u32> {
    let mut process = 0;
    // SAFETY: the handle is open for as long as it is borrowed, and `process` is a valid out pointer.
    match unsafe { GetNamedPipeServerProcessId(client.as_raw_handle(), &mut process) } {
        0 => Err(io::Error::last_os_error()),
        _ => Ok(process),
    }
}

/// The process that opened the pipe that `server` is the serving end of.
pub fn client_process(server: BorrowedHandle<'_>) -> io::Result<u32> {
    let mut process = 0;
    // SAFETY: as above.
    match unsafe { GetNamedPipeClientProcessId(server.as_raw_handle(), &mut process) } {
        0 => Err(io::Error::last_os_error()),
        _ => Ok(process),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn both_kinds_of_access_are_ones_windows_understands() {
        assert!(Access::system_only().is_ok());
        assert!(Access::signed_in_people().is_ok());
        assert!(Access::from_sddl("nonsense").is_err());
    }

    #[test]
    fn the_right_that_people_get_does_not_let_them_make_the_pipe_again() {
        // FILE_CREATE_PIPE_INSTANCE is the same bit as FILE_APPEND_DATA.
        assert_eq!(READ_WRITE & 0x4, 0);
        assert_ne!(READ_WRITE & 0x1, 0, "reading");
        assert_ne!(READ_WRITE & 0x2, 0, "writing");
    }
}
