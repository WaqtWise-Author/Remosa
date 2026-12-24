//! Looking through the folders of the person who is signed in, and opening files the way a double-click does.
//! Nothing here changes a file.

use crate::folders;
use crate::session;
use crate::wide::wide;
use remosa_protocol::{FileEntry, FileKind, FileStatus};
use std::cmp::Ordering;
use std::io;
use std::os::windows::fs::MetadataExt;
use std::path::Path;
use windows_sys::Win32::Foundation::{
    GetLastError, ERROR_ACCESS_DENIED, ERROR_CANCELLED, ERROR_FILE_NOT_FOUND, ERROR_NOT_READY,
    ERROR_NO_ASSOCIATION, ERROR_PATH_NOT_FOUND,
};
use windows_sys::Win32::Storage::FileSystem::{
    GetDriveTypeW, GetLogicalDrives, GetVolumeInformationW, FILE_ATTRIBUTE_DIRECTORY,
    FILE_ATTRIBUTE_HIDDEN, FILE_ATTRIBUTE_SYSTEM,
};
use windows_sys::Win32::System::Com::{
    CoInitializeEx, CoUninitialize, COINIT_APARTMENTTHREADED, COINIT_DISABLE_OLE1DDE,
};
use windows_sys::Win32::System::WindowsProgramming::{
    DRIVE_CDROM, DRIVE_FIXED, DRIVE_RAMDISK, DRIVE_REMOTE, DRIVE_REMOVABLE,
};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{SendInput, INPUT};
use windows_sys::Win32::UI::Shell::{
    FOLDERID_Desktop, FOLDERID_Downloads, ShellExecuteExW, StrCmpLogicalW, SEE_MASK_FLAG_NO_UI,
    SEE_MASK_NOASYNC, SHELLEXECUTEINFOW,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    AllowSetForegroundWindow, ASFW_ANY, SW_SHOWNORMAL,
};

/// Most entries of one folder that are listed.
pub const MAX_ENTRIES: usize = 5_000;

/// Things in a folder are counted up to here.
const MAX_COUNT: usize = 10_000;

/// What the phone can do with this computer's files. The calls may take as long as the drive does.
pub trait Files: Send + Sync {
    /// What is in the folder; the drives and the person's own folders if `path` is empty.
    fn list(&self, path: &str) -> Result<Vec<FileEntry>, FileStatus>;
    /// How many things are in a folder, if that can be told.
    fn count(&self, path: &str) -> Option<u64>;
    /// Opens a file with the program Windows opens it with.
    fn open(&self, path: &str) -> Result<(), FileStatus>;
}

/// The files of this computer, as the person who is signed in sees them.
pub struct ThisComputer;

impl Files for ThisComputer {
    fn list(&self, path: &str) -> Result<Vec<FileEntry>, FileStatus> {
        somebody_is_there()?;
        if path.is_empty() {
            return Ok(start());
        }
        if !is_plain(path) {
            return Err(FileStatus::Failed);
        }
        read_folder(path).map_err(|error| status_of(&error))
    }

    fn count(&self, path: &str) -> Option<u64> {
        if !is_plain(path) {
            return None;
        }
        let entries = std::fs::read_dir(verbatim(path)).ok()?;
        let count = entries
            .flatten()
            .filter(|entry| {
                entry
                    .metadata()
                    .is_ok_and(|m| is_shown(m.file_attributes()))
            })
            .take(MAX_COUNT)
            .count();
        Some(count as u64)
    }

    fn open(&self, path: &str) -> Result<(), FileStatus> {
        somebody_is_there()?;
        if !is_plain(path) {
            return Err(FileStatus::Failed);
        }
        let file = std::fs::metadata(verbatim(path)).map_err(|error| status_of(&error))?;
        if file.is_dir() {
            return Err(FileStatus::Failed);
        }
        double_click(path)
    }
}

/// Whoever is in front of a locked computer is not shown what its owner has.
fn somebody_is_there() -> Result<(), FileStatus> {
    if session::scene().is_locked() {
        Err(FileStatus::Locked)
    } else {
        Ok(())
    }
}

/// Whether this is the full name of something on one of the drives, written the one plain way. Anything else is
/// refused: a name on another computer would have Windows sign in to it, and devices and streams are not files.
fn is_plain(path: &str) -> bool {
    let mut parts = path.split('\\');
    let drive = parts.next().unwrap_or_default().as_bytes();
    if !matches!(drive, [letter, b':'] if letter.is_ascii_alphabetic()) {
        return false;
    }
    let rest: Vec<&str> = parts.collect();
    match rest.as_slice() {
        // "C:" alone is wherever the program happens to be on that drive, not the drive.
        [] => false,
        [""] => true,
        names => names.iter().all(|name| {
            !name.is_empty()
                && !name.ends_with(['.', ' '])
                && !name
                    .chars()
                    .any(|c| c.is_control() || r#"<>:"/|?*"#.contains(c))
        }),
    }
}

/// The same path, for functions that would otherwise stop at 260 characters.
fn verbatim(path: &str) -> String {
    format!(r"\\?\{path}")
}

fn is_shown(attributes: u32) -> bool {
    attributes & (FILE_ATTRIBUTE_HIDDEN | FILE_ATTRIBUTE_SYSTEM) == 0
}

fn read_folder(path: &str) -> io::Result<Vec<FileEntry>> {
    let mut entries: Vec<FileEntry> = std::fs::read_dir(verbatim(path))?
        .flatten()
        .filter_map(|entry| {
            let about = entry.metadata().ok()?;
            let attributes = about.file_attributes();
            if !is_shown(attributes) {
                return None;
            }
            let folder = attributes & FILE_ATTRIBUTE_DIRECTORY != 0;
            Some(FileEntry {
                kind: if folder {
                    FileKind::Folder
                } else {
                    FileKind::File
                },
                // A name that is not text cannot be asked for again.
                name: entry.file_name().into_string().ok()?,
                size: (!folder).then(|| about.file_size()),
                path: None,
            })
        })
        .take(MAX_ENTRIES)
        .collect();
    entries.sort_by(in_order);
    Ok(entries)
}

/// The order Explorer has: folders first, and "2" before "10".
fn in_order(a: &FileEntry, b: &FileEntry) -> Ordering {
    let is_file = |entry: &FileEntry| entry.kind == FileKind::File;
    is_file(a).cmp(&is_file(b)).then_with(|| {
        let (a, b) = (wide(&a.name), wide(&b.name));
        // SAFETY: both are zero-terminated and outlive the call.
        unsafe { StrCmpLogicalW(a.as_ptr(), b.as_ptr()) }.cmp(&0)
    })
}

/// Where looking begins: the drives, then the desktop and the downloads.
fn start() -> Vec<FileEntry> {
    // SAFETY: takes no arguments.
    let letters = unsafe { GetLogicalDrives() };
    let mut places: Vec<FileEntry> = (0..26u8)
        .filter(|n| letters & (1 << n) != 0)
        .map(|n| format!("{}:", char::from(b'A' + n)))
        .filter(|drive| is_usable(&format!("{drive}\\")))
        .map(|drive| FileEntry {
            kind: FileKind::Drive,
            path: Some(format!("{drive}\\")),
            name: drive,
            size: None,
        })
        .collect();
    let folders = [
        ("Desktop", &FOLDERID_Desktop),
        ("Downloads", &FOLDERID_Downloads),
    ];
    for (name, id) in folders {
        // Kept on another computer, it could not be asked for (see `is_plain`).
        let path = folders::known(id)
            .ok()
            .and_then(|path| path.into_os_string().into_string().ok())
            .filter(|path| is_plain(path));
        if let Some(path) = path {
            places.push(FileEntry {
                kind: FileKind::Place,
                name: name.to_owned(),
                size: None,
                path: Some(path),
            });
        }
    }
    places
}

/// Whether there is something in the drive. A network drive is not asked, because one that is away takes long to say so.
fn is_usable(root: &str) -> bool {
    let root = wide(root);
    // SAFETY: `root` is zero-terminated, and what is not wanted may be null.
    unsafe {
        match GetDriveTypeW(root.as_ptr()) {
            DRIVE_FIXED | DRIVE_REMOTE | DRIVE_RAMDISK => true,
            DRIVE_REMOVABLE | DRIVE_CDROM => {
                GetVolumeInformationW(
                    root.as_ptr(),
                    std::ptr::null_mut(),
                    0,
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    std::ptr::null_mut(),
                    0,
                ) != 0
            }
            _ => false,
        }
    }
}

fn status_of(error: &io::Error) -> FileStatus {
    match error.raw_os_error().map(|code| code as u32) {
        Some(code) => status_of_code(code),
        None => FileStatus::Failed,
    }
}

fn status_of_code(code: u32) -> FileStatus {
    /// `FVE_E_LOCKED_VOLUME` as a plain error: a drive that BitLocker has locked.
    const LOCKED_VOLUME: u32 = 0x8031_0000;
    match code {
        ERROR_FILE_NOT_FOUND | ERROR_PATH_NOT_FOUND => FileStatus::NotFound,
        ERROR_ACCESS_DENIED => FileStatus::NoAccess,
        ERROR_NOT_READY | LOCKED_VOLUME => FileStatus::NotReady,
        ERROR_NO_ASSOCIATION => FileStatus::NothingOpensIt,
        _ => FileStatus::Failed,
    }
}

/// Windows lets a program put a window in front of the others only if the last input was its own, and otherwise makes
/// the taskbar button blink. A mouse event that does nothing counts, and what this program starts may do as it may.
fn may_come_to_the_front() {
    // SAFETY: a zeroed structure is a mouse event without movement or buttons; its size is given.
    unsafe {
        let nothing: INPUT = std::mem::zeroed();
        SendInput(1, &nothing, size_of::<INPUT>() as i32);
        AllowSetForegroundWindow(ASFW_ANY);
    }
}

fn double_click(path: &str) -> Result<(), FileStatus> {
    let file = wide(path);
    let folder = Path::new(path).parent().map(wide);
    // SAFETY: the structure is zeroed (which is valid for it) and then filled in; every pointer in it is null or to
    // a zero-terminated string that outlives the call.
    unsafe {
        let com = CoInitializeEx(
            std::ptr::null(),
            (COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE) as u32,
        );
        let mut info: SHELLEXECUTEINFOW = std::mem::zeroed();
        info.cbSize = size_of::<SHELLEXECUTEINFOW>() as u32;
        // The person is at the phone, which says what went wrong.
        info.fMask = SEE_MASK_NOASYNC | SEE_MASK_FLAG_NO_UI;
        info.lpFile = file.as_ptr();
        info.lpDirectory = folder.as_ref().map_or(std::ptr::null(), |f| f.as_ptr());
        info.nShow = SW_SHOWNORMAL;
        may_come_to_the_front();
        let opened = ShellExecuteExW(&mut info);
        let error = GetLastError();
        if com >= 0 {
            CoUninitialize();
        }
        match (opened, error) {
            (0, ERROR_CANCELLED) => Err(FileStatus::NoAccess),
            (0, error) => Err(status_of_code(error)),
            _ => Ok(()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_plain_full_path_on_a_drive_is_looked_at() {
        for yes in [
            r"C:\",
            r"d:\Movies",
            r"D:\Movies\2026\Holiday video.mp4",
            r"C:\صور\.hidden",
        ] {
            assert!(is_plain(yes), "{yes}");
        }
        for no in [
            "",
            "C:",
            "C:Movies",
            r"\\server\share",
            r"\\?\C:\x",
            r"\\.\PhysicalDrive0",
            r"C:\a\..\b",
            r"C:\a\.\b",
            r"C:\a\\b",
            r"C:\a\",
            r"C:\a.",
            r"C:\a ",
            r"C:\a:stream",
            "C:/a",
            "C:\\a\nb",
            "shell:startup",
            "https://example.com",
            r"1:\",
        ] {
            assert!(!is_plain(no), "{no}");
        }
    }

    #[test]
    fn a_folder_is_listed_the_way_explorer_does_without_what_is_hidden() {
        let folder = std::env::temp_dir().join(format!("remosa_files_{}", std::process::id()));
        std::fs::create_dir_all(folder.join("Zebra")).unwrap();
        std::fs::write(folder.join("Zebra").join("one"), b"1").unwrap();
        for (name, bytes) in [("Part 10.mp4", 3), ("Part 2.mp4", 2), ("صورة.jpg", 0)] {
            std::fs::write(folder.join(name), vec![0; bytes]).unwrap();
        }
        let hidden = folder.join("hidden.txt");
        std::fs::write(&hidden, b"x").unwrap();
        let hidden = wide(&hidden);
        // SAFETY: a zero-terminated path.
        unsafe {
            windows_sys::Win32::Storage::FileSystem::SetFileAttributesW(
                hidden.as_ptr(),
                FILE_ATTRIBUTE_HIDDEN,
            )
        };

        let path = folder.to_str().unwrap();
        let found = ThisComputer.list(path);
        let count = ThisComputer.count(&format!(r"{path}\Zebra"));
        let missing = ThisComputer.list(&format!(r"{path}\nothing"));
        let not_a_file = ThisComputer.open(&format!(r"{path}\Zebra"));
        std::fs::remove_dir_all(&folder).unwrap();

        let found: Vec<_> = found
            .unwrap()
            .into_iter()
            .map(|entry| (entry.kind, entry.name, entry.size))
            .collect();
        let file = |name: &str, size| (FileKind::File, name.to_owned(), Some(size));
        assert_eq!(
            found,
            [
                (FileKind::Folder, "Zebra".to_owned(), None),
                file("Part 2.mp4", 2),
                file("Part 10.mp4", 3),
                file("صورة.jpg", 0),
            ]
        );
        assert_eq!(count, Some(1));
        assert_eq!(missing, Err(FileStatus::NotFound));
        assert_eq!(not_a_file, Err(FileStatus::Failed));
    }

    #[test]
    fn it_begins_with_the_drives_and_the_persons_folders() {
        let start = ThisComputer.list("").unwrap();
        let drives: Vec<_> = start
            .iter()
            .filter(|entry| entry.kind == FileKind::Drive)
            .collect();
        assert!(drives.iter().any(|drive| drive.name == "C:"));
        for entry in &start {
            let path = entry.path.as_deref().expect("where it is");
            assert!(is_plain(path), "{path}");
        }
    }
}
