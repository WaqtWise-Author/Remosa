//! Showing a phone what is in the folders of this computer, and opening files for it.
//!
//! A folder can hold more than one datagram does, so the phone asks for it part by part, and asks again for what
//! gets lost. Each phone's last listing is kept for that. Its last request to open a file is kept too, so that a
//! lost answer does not open the file twice.

use remosa_platform::files::Files;
use remosa_protocol::{FileEntry, FileKind, FileStatus, ServerMessage, MAX_PAGE_BYTES};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::OnceCell;

/// How long finding out what the folders in a folder hold may take. The rest are listed without that.
const COUNTING: Duration = Duration::from_millis(300);

type Listing = Result<Vec<FileEntry>, FileStatus>;

/// A request, and what came of it, which whoever repeats the request waits for too.
struct Asked<T> {
    request: u8,
    path: String,
    outcome: Arc<OnceCell<T>>,
}

/// The last request of one kind.
struct Last<T>(Mutex<Option<Asked<T>>>);

impl<T> Default for Last<T> {
    fn default() -> Self {
        Self(Mutex::new(None))
    }
}

impl<T> Last<T> {
    /// Where the outcome of this request is, or will be. A repeated request gets the same one.
    fn outcome(&self, request: u8, path: &str) -> Arc<OnceCell<T>> {
        let mut last = self.0.lock().unwrap();
        match &*last {
            Some(asked) if asked.request == request && asked.path == path => {
                Arc::clone(&asked.outcome)
            }
            _ => {
                let outcome = Arc::new(OnceCell::new());
                *last = Some(Asked {
                    request,
                    path: path.to_owned(),
                    outcome: Arc::clone(&outcome),
                });
                outcome
            }
        }
    }
}

/// What is remembered of one phone's requests, for as long as it stays connected.
#[derive(Default)]
pub struct PhoneFiles {
    listed: Last<Listing>,
    opened: Last<FileStatus>,
}

impl PhoneFiles {
    /// The part of a folder that begins at `offset`.
    pub async fn list(
        &self,
        files: Arc<dyn Files>,
        request: u8,
        offset: u16,
        path: String,
    ) -> ServerMessage {
        let outcome = self.listed.outcome(request, &path);
        let listing = outcome
            .get_or_init(|| async move {
                tokio::task::spawn_blocking(move || read(files.as_ref(), &path, COUNTING))
                    .await
                    .unwrap_or(Err(FileStatus::Failed))
            })
            .await;
        page(listing, request, offset)
    }

    /// Opens a file, once however often it is asked for.
    pub async fn open(&self, files: Arc<dyn Files>, request: u8, path: String) -> ServerMessage {
        let outcome = self.opened.outcome(request, &path);
        let status = *outcome
            .get_or_init(|| async move {
                tokio::task::spawn_blocking(move || files.open(&path))
                    .await
                    .unwrap_or(Err(FileStatus::Failed))
                    .err()
                    .unwrap_or(FileStatus::Done)
            })
            .await;
        ServerMessage::FileOpened { request, status }
    }
}

fn read(files: &dyn Files, path: &str, counting: Duration) -> Listing {
    let mut entries = files.list(path)?;
    let begun = Instant::now();
    let folders = entries
        .iter_mut()
        .filter(|entry| entry.kind == FileKind::Folder);
    for folder in folders {
        if begun.elapsed() >= counting {
            break;
        }
        let separator = if path.ends_with('\\') { "" } else { "\\" };
        folder.size = files.count(&format!("{path}{separator}{}", folder.name));
    }
    Ok(entries)
}

fn page(listing: &Listing, request: u8, offset: u16) -> ServerMessage {
    let (status, all) = match listing {
        Ok(entries) => (FileStatus::Done, entries.as_slice()),
        Err(status) => (*status, &[][..]),
    };
    let mut room = MAX_PAGE_BYTES;
    let entries = all
        .iter()
        .skip(usize::from(offset))
        .take_while(|entry| {
            let fits = entry.encoded_len() <= room;
            room = room.saturating_sub(entry.encoded_len());
            fits
        })
        .cloned()
        .collect();
    ServerMessage::FilesPage {
        request,
        status,
        offset,
        total: u16::try_from(all.len()).unwrap_or(u16::MAX),
        entries,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(kind: FileKind, name: &str) -> FileEntry {
        FileEntry {
            kind,
            name: name.to_owned(),
            size: None,
            path: None,
        }
    }

    /// A folder with three folders in it, each of which takes `slow` to count.
    struct Fake {
        slow: Duration,
        counted: Mutex<Vec<String>>,
    }

    impl Files for Fake {
        fn list(&self, _: &str) -> Listing {
            Ok(vec![
                entry(FileKind::Folder, "a"),
                entry(FileKind::Folder, "b"),
                entry(FileKind::Folder, "c"),
                entry(FileKind::File, "d"),
            ])
        }
        fn count(&self, path: &str) -> Option<u64> {
            std::thread::sleep(self.slow);
            self.counted.lock().unwrap().push(path.to_owned());
            Some(4)
        }
        fn open(&self, _: &str) -> Result<(), FileStatus> {
            Ok(())
        }
    }

    fn sizes(listing: Listing) -> Vec<Option<u64>> {
        listing.unwrap().into_iter().map(|e| e.size).collect()
    }

    #[test]
    fn folders_say_how_much_is_in_them() {
        let fake = Fake {
            slow: Duration::ZERO,
            counted: Mutex::default(),
        };
        let all = [Some(4), Some(4), Some(4), None];
        assert_eq!(
            sizes(read(&fake, "D:\\", Duration::from_secs(60))),
            all,
            "a file is not counted"
        );
        read(&fake, "D:\\x", Duration::from_secs(60)).unwrap();
        assert_eq!(
            *fake.counted.lock().unwrap(),
            ["D:\\a", "D:\\b", "D:\\c", "D:\\x\\a", "D:\\x\\b", "D:\\x\\c"]
        );
    }

    #[test]
    fn a_slow_drive_is_listed_without_counting_everything() {
        let fake = Fake {
            slow: Duration::from_millis(40),
            counted: Mutex::default(),
        };
        assert_eq!(
            sizes(read(&fake, "D:\\", Duration::from_millis(20))),
            [Some(4), None, None, None]
        );
    }

    #[test]
    fn the_parts_of_a_long_folder_put_together_are_the_folder() {
        let all: Vec<FileEntry> = (0..500)
            .map(|n| entry(FileKind::File, &format!("Ein Ordner mit Bildern {n}.jpeg")))
            .collect();
        let listing = Ok(all.clone());
        let mut got: Vec<FileEntry> = Vec::new();
        while got.len() < all.len() {
            let message = page(&listing, 3, got.len() as u16);
            let mut bytes = bytes::BytesMut::new();
            message.encode(&mut bytes).unwrap();
            assert!(bytes.len() <= 1200, "fits in one datagram");
            let ServerMessage::FilesPage {
                request,
                status,
                offset,
                total,
                entries,
            } = message
            else {
                panic!("a page");
            };
            assert_eq!((request, status), (3, FileStatus::Done));
            assert_eq!((usize::from(offset), total), (got.len(), 500));
            assert!(!entries.is_empty(), "it gets on");
            got.extend(entries);
        }
        assert_eq!(got, all);
    }

    #[test]
    fn even_the_longest_name_fits() {
        // 255 characters of three bytes each, which is as long as Windows lets a name be.
        let listing = Ok(vec![entry(FileKind::File, &"한".repeat(255))]);
        let ServerMessage::FilesPage { entries, .. } = page(&listing, 0, 0) else {
            panic!("a page");
        };
        assert_eq!(entries.len(), 1);
    }

    #[test]
    fn beyond_the_end_there_is_nothing_and_a_failure_says_what_it_was() {
        let listing = Ok(vec![entry(FileKind::File, "a")]);
        assert_eq!(
            page(&listing, 1, 9),
            ServerMessage::FilesPage {
                request: 1,
                status: FileStatus::Done,
                offset: 9,
                total: 1,
                entries: vec![],
            }
        );
        assert_eq!(
            page(&Err(FileStatus::NoAccess), 2, 0),
            ServerMessage::FilesPage {
                request: 2,
                status: FileStatus::NoAccess,
                offset: 0,
                total: 0,
                entries: vec![],
            }
        );
    }
}
