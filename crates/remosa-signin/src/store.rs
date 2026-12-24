//! What the service needs to serve a phone before anybody has signed in: this PC's identity, so that the phone knows
//! it, and the phones that are paired. The tray program hands both over; they are kept in a folder that only the
//! system and administrators can open.

use remosa_crypto::{CryptoError, IdentityStore, PairingStore};
use std::io;
use std::path::{Path, PathBuf};
use std::time::Duration;

const IDENTITY: &str = "identity.key";
const PHONES: &str = "trusted_clients.json";
const PORT: &str = "port.txt";

/// What the tray program hands over.
#[derive(Clone, PartialEq, Eq)]
pub struct Share {
    /// The private half of the PC's identity.
    pub identity: [u8; 32],
    /// The UDP port phones find this PC at.
    pub port: u16,
    /// The public keys of the paired phones.
    pub phones: Vec<[u8; 32]>,
}

/// Says nothing of the key, so that it cannot end up in a log.
impl std::fmt::Debug for Share {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            f,
            "Share {{ port: {}, phones: {} }}",
            self.port,
            self.phones.len()
        )
    }
}

/// The folder it is kept in.
#[derive(Debug, Clone)]
pub struct Store {
    folder: PathBuf,
}

impl Store {
    pub fn new(folder: PathBuf) -> Self {
        Self { folder }
    }

    pub fn folder(&self) -> &Path {
        &self.folder
    }

    /// Keeps `share` in place of what was kept before. With no phones in it there is nobody to serve, so the
    /// identity is not kept either. If it cannot be kept, nothing is served from what was there before: it may list a
    /// phone that has been unpaired since.
    pub fn save(&self, share: &Share) -> Result<(), CryptoError> {
        if share.phones.is_empty() {
            return Ok(self.clear()?);
        }
        let outcome = patiently(|| self.write(share));
        if outcome.is_err() {
            let _ = self.clear();
        }
        outcome
    }

    fn write(&self, share: &Share) -> Result<(), CryptoError> {
        std::fs::create_dir_all(&self.folder)?;
        // The identity last: without it the rest is not used.
        PairingStore::load_or_default(self.folder.join(PHONES)).replace(&share.phones)?;
        std::fs::write(self.folder.join(PORT), share.port.to_string())?;
        IdentityStore::save(&self.folder.join(IDENTITY), &share.identity)
    }

    /// What is kept, if anything is and it can be read.
    pub fn load(&self) -> Option<Share> {
        // Never a new one, which no phone would know.
        let identity = IdentityStore::load(&self.folder.join(IDENTITY)).ok()?.0;
        let phones = PairingStore::load_or_default(self.folder.join(PHONES)).trusted_keys();
        if phones.is_empty() {
            return None;
        }
        let port = std::fs::read_to_string(self.folder.join(PORT)).ok()?;
        Some(Share {
            identity,
            port: port.trim().parse().ok()?,
            phones,
        })
    }

    /// Forgets everything. An error says that some of it is still there.
    pub fn clear(&self) -> io::Result<()> {
        // The identity first: without it nobody is served, whatever is left.
        let files = [IDENTITY, PHONES, PORT].map(|name| self.folder.join(name));
        patiently(|| {
            let mut outcome = Ok(());
            for file in &files {
                match std::fs::remove_file(file) {
                    Err(error) if error.kind() != io::ErrorKind::NotFound => outcome = Err(error),
                    _ => {}
                }
            }
            outcome
        })?;
        // The folder goes only if nothing else is in it, which is no error. A file that somebody still had open when
        // it was deleted counts as being in it until they close it.
        let _ = patiently(|| match std::fs::remove_dir(&self.folder) {
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
            outcome => outcome,
        });
        Ok(())
    }
}

/// Does `what`, again if need be for up to a second: a virus scanner or a backup may have a file open for a moment.
fn patiently<E>(mut what: impl FnMut() -> Result<(), E>) -> Result<(), E> {
    let mut tries = 20;
    loop {
        tries -= 1;
        match what() {
            Err(_) if tries > 0 => std::thread::sleep(Duration::from_millis(50)),
            outcome => return outcome,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Scratch(Store);

    impl Scratch {
        fn new(name: &str) -> Self {
            let folder =
                std::env::temp_dir().join(format!("remosa-store-{name}-{}", std::process::id()));
            let _ = std::fs::remove_dir_all(&folder);
            Self(Store::new(folder))
        }
    }

    impl Drop for Scratch {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(self.0.folder());
        }
    }

    fn share(phones: &[u8]) -> Share {
        Share {
            identity: [7; 32],
            port: 5001,
            phones: phones.iter().map(|&n| [n; 32]).collect(),
        }
    }

    #[test]
    fn what_was_handed_over_comes_back() {
        let store = Scratch::new("back");
        assert_eq!(store.0.load(), None);
        store.0.save(&share(&[1, 2])).unwrap();
        assert_eq!(store.0.load(), Some(share(&[1, 2])));
    }

    #[test]
    fn a_phone_that_was_unpaired_is_forgotten() {
        let store = Scratch::new("unpaired");
        store.0.save(&share(&[1, 2])).unwrap();
        store.0.save(&share(&[2])).unwrap();
        assert_eq!(store.0.load(), Some(share(&[2])));
    }

    #[test]
    fn with_no_phones_nothing_is_kept_not_even_the_identity() {
        let store = Scratch::new("none");
        store.0.save(&share(&[1])).unwrap();
        store.0.save(&share(&[])).unwrap();
        assert_eq!(store.0.load(), None);
        assert!(!store.0.folder().exists());
    }

    #[test]
    fn a_missing_identity_is_not_replaced_by_a_new_one() {
        let store = Scratch::new("missing");
        store.0.save(&share(&[1])).unwrap();
        std::fs::remove_file(store.0.folder().join(IDENTITY)).unwrap();
        assert_eq!(store.0.load(), None);
        assert!(!store.0.folder().join(IDENTITY).exists());
    }

    #[test]
    fn the_key_is_not_in_what_a_log_would_show() {
        assert_eq!(
            format!("{:?}", share(&[1])),
            "Share { port: 5001, phones: 1 }"
        );
    }

    /// Opens `path` the way a virus scanner may: nobody else can delete it meanwhile.
    fn hold(path: &Path) -> std::fs::File {
        use std::os::windows::fs::OpenOptionsExt;
        const FILE_SHARE_READ: u32 = 1;
        std::fs::OpenOptions::new()
            .read(true)
            .share_mode(FILE_SHARE_READ)
            .open(path)
            .unwrap()
    }

    #[test]
    fn a_phone_is_forgotten_even_if_its_file_is_in_use_for_a_moment() {
        let store = Scratch::new("held-briefly");
        store.0.save(&share(&[1])).unwrap();
        let held = hold(&store.0.folder().join(PHONES));
        let release = std::thread::spawn(move || {
            std::thread::sleep(std::time::Duration::from_millis(150));
            drop(held);
        });
        store.0.save(&share(&[])).unwrap();
        release.join().unwrap();
        assert!(!store.0.folder().exists());
    }

    #[test]
    fn not_being_able_to_forget_a_phone_is_an_error() {
        let store = Scratch::new("held");
        store.0.save(&share(&[1])).unwrap();
        let held = hold(&store.0.folder().join(PHONES));
        assert!(store.0.save(&share(&[])).is_err());
        // Without the identity nobody is served, whatever is left.
        assert_eq!(store.0.load(), None);
        drop(held);
        store.0.save(&share(&[])).unwrap();
        assert!(!store.0.folder().exists());
    }
}
