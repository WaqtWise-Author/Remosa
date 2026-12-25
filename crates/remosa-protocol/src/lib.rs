use bytes::{Buf, BufMut, BytesMut};
use thiserror::Error;

pub const WIRE_HANDSHAKE_INIT: u8 = 0xC0;
pub const WIRE_HANDSHAKE_RESP: u8 = 0xC1;
pub const WIRE_TRANSPORT: u8 = 0xC2;
pub const WIRE_DISCOVERY_PROBE: u8 = 0xC3;
pub const WIRE_DISCOVERY_REPLY: u8 = 0xC4;
pub const WIRE_PAIRING_INTRO_REQ: u8 = 0xC5;
pub const WIRE_PAIRING_INTRO_RESP: u8 = 0xC6;
/// Sent instead of a handshake response when the server will not accept this
/// device (it has not been paired and pairing is closed). Clients that predate
/// it see an unexpected reply and fail the handshake at once instead of timing out.
pub const WIRE_PAIRING_REJECTED: u8 = 0xC7;

/// The release this build belongs to, such as `2.0.0-alpha.4`. The release workflow passes the whole tag as
/// `REMOSA_RELEASE_VERSION`; a build made any other way is the version in `Cargo.toml`, which has no pre-release
/// part. It is what the program says it is, and what update checks compare with.
pub const RELEASE_VERSION: &str = match option_env!("REMOSA_RELEASE_VERSION") {
    Some(version) if !version.is_empty() => version,
    _ => env!("CARGO_PKG_VERSION"),
};

pub const REMOSA_PORT: u16 = 27631;
pub const REMOSA_MULTICAST_GROUP: &str = "239.255.42.68";
pub const REMOSA_DISCOVERY_MAGIC: &[u8; 8] = &[0x7C, 0x1D, 0xE2, 0x95, 0x4A, 0xB6, 0x08, 0xD3];
pub const REMOSA_DISCOVERY_MAGIC_ALT: &[u8; 8] = b"REMOSA!!";

pub const MSG_TYPE_MOUSE_MOVE: u8 = 0x01;
pub const MSG_TYPE_MOUSE_BUTTON: u8 = 0x02;
pub const MSG_TYPE_SCROLL: u8 = 0x03;
pub const MSG_TYPE_KEY_PRESS: u8 = 0x04;
pub const MSG_TYPE_KEY_RELEASE: u8 = 0x05;
pub const MSG_TYPE_TEXT_INPUT: u8 = 0x06;
pub const MSG_TYPE_MEDIA_CMD: u8 = 0x07;
pub const MSG_TYPE_VOLUME_CMD: u8 = 0x08;
pub const MSG_TYPE_LOCK_SCREEN: u8 = 0x09;
pub const MSG_TYPE_CLIPBOARD_GET: u8 = 0x0E;
pub const MSG_TYPE_CLIPBOARD_SET: u8 = 0x0F;
pub const MSG_TYPE_LAUNCH_ACTION: u8 = 0x10;
pub const MSG_TYPE_NOW_PLAYING_Q: u8 = 0x11;
pub const MSG_TYPE_HOST_INFO_Q: u8 = 0x12;
pub const MSG_TYPE_SCREEN_WATCH: u8 = 0x13;
pub const MSG_TYPE_SCREEN_STOP: u8 = 0x14;
pub const MSG_TYPE_SCREEN_ACK: u8 = 0x15;
pub const MSG_TYPE_SCREEN_POINTER: u8 = 0x16;
pub const MSG_TYPE_FILES_LIST: u8 = 0x17;
pub const MSG_TYPE_FILE_OPEN: u8 = 0x18;

pub const MSG_TYPE_CLIPBOARD_DATA: u8 = 0x80;
pub const MSG_TYPE_NOW_PLAYING: u8 = 0x81;
pub const MSG_TYPE_HOST_INFO: u8 = 0x82;
pub const MSG_TYPE_SCREEN_INFO: u8 = 0x83;
pub const MSG_TYPE_SCREEN_TILE: u8 = 0x84;
pub const MSG_TYPE_SCREEN_CURSOR: u8 = 0x85;
pub const MSG_TYPE_GOING_TO_SLEEP: u8 = 0x86;
pub const MSG_TYPE_FILES_PAGE: u8 = 0x87;
pub const MSG_TYPE_FILE_OPENED: u8 = 0x88;

#[derive(Error, Debug, PartialEq, Eq)]
pub enum ProtocolError {
    #[error("Datagram is empty")]
    EmptyPacket,
    #[error("Buffer too short: expected at least {expected}, got {actual}")]
    BufferTooShort { expected: usize, actual: usize },
    #[error("Unknown envelope tag: 0x{0:02X}")]
    UnknownEnvelopeTag(u8),
    #[error("Unknown message type: 0x{0:02X}")]
    UnknownMessageType(u8),
    #[error("Invalid UTF-8 payload: {0}")]
    InvalidUtf8(#[from] std::string::FromUtf8Error),
    #[error("Unknown enum value {0}")]
    InvalidEnumValue(u8),
    #[error("Payload exceeds maximum size: {size} > {max}")]
    PayloadTooLarge { size: usize, max: usize },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum MouseButtonKind {
    Left = 0x00,
    Right = 0x01,
    Middle = 0x02,
}

impl TryFrom<u8> for MouseButtonKind {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0x00 => Ok(Self::Left),
            0x01 => Ok(Self::Right),
            0x02 => Ok(Self::Middle),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum MediaAction {
    PlayPause = 0x00,
    Next = 0x01,
    Prev = 0x02,
    Stop = 0x03,
}

impl TryFrom<u8> for MediaAction {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0x00 => Ok(Self::PlayPause),
            0x01 => Ok(Self::Next),
            0x02 => Ok(Self::Prev),
            0x03 => Ok(Self::Stop),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum VolumeDirection {
    Up = 0x00,
    Down = 0x01,
    Mute = 0x02,
}

impl TryFrom<u8> for VolumeDirection {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0x00 => Ok(Self::Up),
            0x01 => Ok(Self::Down),
            0x02 => Ok(Self::Mute),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum SystemAction {
    ShowDesktop = 0x00,
    TaskView = 0x01,
    Browser = 0x02,
    FileManager = 0x03,
    TaskManager = 0x04,
    Screenshot = 0x05,
    /// Closes the video player if it is open, else the window in front.
    CloseWindow = 0x06,
    Sleep = 0x07,
    /// Only where the server offers [`capabilities::HIBERNATE`].
    Hibernate = 0x08,
    Restart = 0x09,
    ShutDown = 0x0A,
}

impl TryFrom<u8> for SystemAction {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0x00 => Ok(Self::ShowDesktop),
            0x01 => Ok(Self::TaskView),
            0x02 => Ok(Self::Browser),
            0x03 => Ok(Self::FileManager),
            0x04 => Ok(Self::TaskManager),
            0x05 => Ok(Self::Screenshot),
            0x06 => Ok(Self::CloseWindow),
            0x07 => Ok(Self::Sleep),
            0x08 => Ok(Self::Hibernate),
            0x09 => Ok(Self::Restart),
            0x0A => Ok(Self::ShutDown),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

/// Operating system of the machine running the server. Remosa's server is for
/// Windows; the byte stays in the protocol so that a phone can still tell a
/// server that says so from one that reports nothing.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
#[repr(u8)]
pub enum HostOs {
    /// Not reported, or an operating system this version does not know. Clients
    /// should behave as they did before hosts reported anything (Windows).
    #[default]
    Unknown = 0,
    Windows = 1,
}

impl From<u8> for HostOs {
    /// Never fails: a server may report an OS this version does not know.
    fn from(val: u8) -> Self {
        match val {
            1 => Self::Windows,
            _ => Self::Unknown,
        }
    }
}

/// Feature bits in [`HostInfo::capabilities`].
pub mod capabilities {
    /// The server can report what is playing (`NowPlaying` replies carry real data).
    pub const NOW_PLAYING: u8 = 0x01;
    /// The server can read and write the clipboard.
    pub const CLIPBOARD: u8 = 0x02;
    /// The server can show what is on its screen (`ScreenWatch`).
    pub const SCREEN: u8 = 0x04;
    /// The folders can be looked through, and files opened, from the phone.
    pub const FILES: u8 = 0x08;
    /// It knows [`SystemAction::CloseWindow`](super::SystemAction::CloseWindow).
    pub const CLOSE_WINDOW: u8 = 0x10;
    /// It can be put to sleep, restarted and shut down.
    pub const POWER: u8 = 0x20;
    /// It can hibernate too: Windows has that switched on.
    pub const HIBERNATE: u8 = 0x40;
}

/// What a pointer does once it is where a [`ClientMessage::ScreenPointer`] puts it. Both are in one message, so
/// that a lost packet can never make a click land where the pointer was before.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PointerAction {
    Move,
    Press(MouseButtonKind),
    Release(MouseButtonKind),
    Click(MouseButtonKind),
}

impl PointerAction {
    fn encode(self) -> [u8; 2] {
        match self {
            Self::Move => [0, 0],
            Self::Press(button) => [1, button as u8],
            Self::Release(button) => [2, button as u8],
            Self::Click(button) => [3, button as u8],
        }
    }

    fn decode(kind: u8, button: u8) -> Result<Self, ProtocolError> {
        match kind {
            0 => Ok(Self::Move),
            1 => Ok(Self::Press(button.try_into()?)),
            2 => Ok(Self::Release(button.try_into()?)),
            3 => Ok(Self::Click(button.try_into()?)),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

/// What an entry of a folder is.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FileKind {
    Folder = 0,
    File = 1,
    Drive = 2,
    /// A folder of the person's that is offered at the start, such as their downloads.
    Place = 3,
}

impl TryFrom<u8> for FileKind {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0 => Ok(Self::Folder),
            1 => Ok(Self::File),
            2 => Ok(Self::Drive),
            3 => Ok(Self::Place),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

/// Something in a folder.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FileEntry {
    pub kind: FileKind,
    pub name: String,
    /// Bytes in a file, things in a folder; `None` if that is not known.
    pub size: Option<u64>,
    /// Where it is, if that does not follow from the folder and the name.
    pub path: Option<String>,
}

impl FileEntry {
    /// Bytes this takes in a [`ServerMessage::FilesPage`].
    pub fn encoded_len(&self) -> usize {
        1 + 8 + 2 + self.name.len() + 2 + self.path.as_ref().map_or(0, String::len)
    }
}

/// How a request about files went.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum FileStatus {
    Done = 0,
    /// It is not there (any more).
    NotFound = 1,
    /// Windows does not let the person see it.
    NoAccess = 2,
    /// A drive with nothing in it, or one that is locked.
    NotReady = 3,
    /// No program on the computer opens such files.
    NothingOpensIt = 4,
    /// The computer is locked, or nobody has signed in.
    Locked = 5,
    /// Not a path that may be asked for, or something else went wrong.
    Failed = 6,
}

impl From<u8> for FileStatus {
    /// Never fails: what this version does not know did not work.
    fn from(val: u8) -> Self {
        match val {
            0 => Self::Done,
            1 => Self::NotFound,
            2 => Self::NoAccess,
            3 => Self::NotReady,
            4 => Self::NothingOpensIt,
            5 => Self::Locked,
            _ => Self::Failed,
        }
    }
}

/// Most bytes of a path that is asked for.
pub const MAX_PATH_BYTES: usize = 1200;

/// Most bytes of the entries in one [`ServerMessage::FilesPage`], so that it fits in one datagram.
pub const MAX_PAGE_BYTES: usize = 1150;

fn put_text(buf: &mut BytesMut, text: &str) -> Result<(), ProtocolError> {
    let length = u16::try_from(text.len()).map_err(|_| ProtocolError::PayloadTooLarge {
        size: text.len(),
        max: u16::MAX as usize,
    })?;
    buf.put_u16_le(length);
    buf.put_slice(text.as_bytes());
    Ok(())
}

fn get_text(buf: &mut &[u8]) -> Result<String, ProtocolError> {
    need(buf, 2)?;
    let length = usize::from(buf.get_u16_le());
    need(buf, length)?;
    let text = String::from_utf8(buf[..length].to_vec())?;
    buf.advance(length);
    Ok(text)
}

/// Most bytes of [`ClientMessage::ScreenAck::received`]: the latest 256 packets.
pub const MAX_ACK_BYTES: usize = 32;

/// Whether the screen can be seen, in [`ScreenInfo::state`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum ScreenState {
    Showing = 0,
    /// Windows shows the page for the PIN or an administrator prompt, which programs may not see.
    Locked = 1,
    /// Another phone is watching.
    Busy = 2,
    /// It could not be read.
    Unavailable = 3,
}

impl TryFrom<u8> for ScreenState {
    type Error = ProtocolError;
    fn try_from(val: u8) -> Result<Self, Self::Error> {
        match val {
            0 => Ok(Self::Showing),
            1 => Ok(Self::Locked),
            2 => Ok(Self::Busy),
            3 => Ok(Self::Unavailable),
            other => Err(ProtocolError::InvalidEnumValue(other)),
        }
    }
}

/// What is being shown. The picture is cut into squares of `tile` pixels, numbered row by row from the top left;
/// those on the right and at the bottom are as large as what is left.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScreenInfo {
    /// Changes whenever the picture starts afresh (another monitor or size). Pieces of any other stream are old.
    pub stream: u8,
    pub state: ScreenState,
    pub width: u16,
    pub height: u16,
    pub tile: u16,
    pub monitor: u8,
    pub monitors: u8,
}

/// One packet's worth of a tile's JPEG.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ScreenTile {
    pub stream: u8,
    /// Numbers the packets of a stream, those sent again included. This is what is acknowledged.
    pub seq: u32,
    pub tile: u16,
    /// Counts what the tile has shown, so that pieces of two pictures are never mixed.
    pub version: u16,
    pub part: u8,
    pub parts: u8,
    pub data: Vec<u8>,
}

/// Where the pointer is, in 65536ths of the monitor.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScreenCursor {
    pub stream: u8,
    pub visible: bool,
    pub x: u16,
    pub y: u16,
}

fn need(buf: &[u8], expected: usize) -> Result<(), ProtocolError> {
    if buf.len() < expected {
        return Err(ProtocolError::BufferTooShort {
            expected,
            actual: buf.len(),
        });
    }
    Ok(())
}

/// The hardware address of a network card.
pub type MacAddress = [u8; 6];

/// Most network cards a server names in [`HostInfo::wake`].
pub const MAX_WAKE_ADDRESSES: usize = 4;

/// What a server tells a phone about itself.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct HostInfo {
    pub os: HostOs,
    /// Bitmask of [`capabilities`].
    pub capabilities: u8,
    /// Server version as `(major, minor, patch)`.
    pub version: (u8, u8, u8),
    /// The network cards a wake-up packet can be addressed to while the computer sleeps, the likeliest first.
    /// At most [`MAX_WAKE_ADDRESSES`] are sent.
    pub wake: Vec<MacAddress>,
}

impl HostInfo {
    pub fn supports(&self, capability: u8) -> bool {
        self.capabilities & capability != 0
    }
}

pub mod modifiers {
    pub const LCTRL: u8 = 0x01;
    pub const LSHIFT: u8 = 0x02;
    pub const LALT: u8 = 0x04;
    pub const LMETA: u8 = 0x08;
    pub const RCTRL: u8 = 0x10;
    pub const RSHIFT: u8 = 0x20;
    pub const RALT: u8 = 0x40;
    pub const RMETA: u8 = 0x80;
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct NowPlayingState {
    pub is_playing: bool,
    pub position_ms: Option<i64>,
    pub duration_ms: Option<i64>,
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub source_app: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum ClientMessage {
    MouseMove {
        dx: i16,
        dy: i16,
    },
    MouseButton {
        button: MouseButtonKind,
        pressed: bool,
    },
    Scroll {
        delta: i16,
    },
    KeyPress {
        keycode: u16,
        mods: u8,
    },
    KeyRelease {
        keycode: u16,
        mods: u8,
    },
    TextInput(String),
    MediaCmd(MediaAction),
    VolumeCmd(VolumeDirection),
    LockScreen,
    ClipboardGet,
    ClipboardSet(String),
    LaunchAction(SystemAction),
    NowPlayingQuery,
    HostInfoQuery,
    /// Show me the screen. Said again every second for as long as it is wanted.
    ScreenWatch {
        /// The widest picture that is of any use.
        max_width: u16,
        monitor: u8,
        /// Any number that is not the last one asks for the whole picture afresh.
        view: u8,
    },
    ScreenStop,
    /// Which packets of the picture have arrived.
    ScreenAck {
        stream: u8,
        highest: u32,
        /// Bit `n` (the lowest of a byte first) says whether `highest - n` arrived.
        received: Vec<u8>,
    },
    /// Puts the pointer somewhere on the picture, in 65536ths of the monitor, and does something there.
    ScreenPointer {
        monitor: u8,
        x: u16,
        y: u16,
        action: PointerAction,
    },
    /// What is in a folder, from the entry with the number `offset` on. No path asks for the drives and the
    /// person's own folders.
    FilesList {
        /// Comes back with the answer. The same number and path again mean the same listing, further on.
        request: u8,
        offset: u16,
        path: String,
    },
    /// Opens a file with the program Windows opens it with. Said again with the same number until it is answered,
    /// and done once.
    FileOpen {
        request: u8,
        path: String,
    },
}

impl ClientMessage {
    pub fn encode(&self, buf: &mut BytesMut) -> Result<(), ProtocolError> {
        match self {
            Self::MouseMove { dx, dy } => {
                buf.put_u8(MSG_TYPE_MOUSE_MOVE);
                buf.put_i16_le(*dx);
                buf.put_i16_le(*dy);
            }
            Self::MouseButton { button, pressed } => {
                buf.put_u8(MSG_TYPE_MOUSE_BUTTON);
                buf.put_u8(*button as u8);
                buf.put_u8(if *pressed { 1 } else { 0 });
            }
            Self::Scroll { delta } => {
                buf.put_u8(MSG_TYPE_SCROLL);
                buf.put_i16_le(*delta);
            }
            Self::KeyPress { keycode, mods } => {
                buf.put_u8(MSG_TYPE_KEY_PRESS);
                buf.put_u16_le(*keycode);
                buf.put_u8(*mods);
            }
            Self::KeyRelease { keycode, mods } => {
                buf.put_u8(MSG_TYPE_KEY_RELEASE);
                buf.put_u16_le(*keycode);
                buf.put_u8(*mods);
            }
            Self::TextInput(text) => {
                let bytes = text.as_bytes();
                if bytes.len() > u16::MAX as usize {
                    return Err(ProtocolError::PayloadTooLarge {
                        size: bytes.len(),
                        max: u16::MAX as usize,
                    });
                }
                buf.put_u8(MSG_TYPE_TEXT_INPUT);
                buf.put_u16_le(bytes.len() as u16);
                buf.put_slice(bytes);
            }
            Self::MediaCmd(action) => {
                buf.put_u8(MSG_TYPE_MEDIA_CMD);
                buf.put_u8(*action as u8);
            }
            Self::VolumeCmd(direction) => {
                buf.put_u8(MSG_TYPE_VOLUME_CMD);
                buf.put_u8(*direction as u8);
            }
            Self::LockScreen => {
                buf.put_u8(MSG_TYPE_LOCK_SCREEN);
            }
            Self::ClipboardGet => {
                buf.put_u8(MSG_TYPE_CLIPBOARD_GET);
            }
            Self::ClipboardSet(text) => {
                let bytes = text.as_bytes();
                if bytes.len() > u16::MAX as usize {
                    return Err(ProtocolError::PayloadTooLarge {
                        size: bytes.len(),
                        max: u16::MAX as usize,
                    });
                }
                buf.put_u8(MSG_TYPE_CLIPBOARD_SET);
                buf.put_u16_le(bytes.len() as u16);
                buf.put_slice(bytes);
            }
            Self::LaunchAction(action) => {
                buf.put_u8(MSG_TYPE_LAUNCH_ACTION);
                buf.put_u8(*action as u8);
            }
            Self::NowPlayingQuery => {
                buf.put_u8(MSG_TYPE_NOW_PLAYING_Q);
            }
            Self::HostInfoQuery => {
                buf.put_u8(MSG_TYPE_HOST_INFO_Q);
            }
            Self::ScreenWatch {
                max_width,
                monitor,
                view,
            } => {
                buf.put_u8(MSG_TYPE_SCREEN_WATCH);
                buf.put_u16_le(*max_width);
                buf.put_u8(*monitor);
                buf.put_u8(*view);
            }
            Self::ScreenStop => buf.put_u8(MSG_TYPE_SCREEN_STOP),
            Self::ScreenAck {
                stream,
                highest,
                received,
            } => {
                buf.put_u8(MSG_TYPE_SCREEN_ACK);
                buf.put_u8(*stream);
                buf.put_u32_le(*highest);
                buf.put_slice(&received[..received.len().min(MAX_ACK_BYTES)]);
            }
            Self::ScreenPointer {
                monitor,
                x,
                y,
                action,
            } => {
                buf.put_u8(MSG_TYPE_SCREEN_POINTER);
                buf.put_u8(*monitor);
                buf.put_u16_le(*x);
                buf.put_u16_le(*y);
                buf.put_slice(&action.encode());
            }
            Self::FilesList {
                request,
                offset,
                path,
            } => {
                buf.put_u8(MSG_TYPE_FILES_LIST);
                buf.put_u8(*request);
                buf.put_u16_le(*offset);
                put_text(buf, path)?;
            }
            Self::FileOpen { request, path } => {
                buf.put_u8(MSG_TYPE_FILE_OPEN);
                buf.put_u8(*request);
                put_text(buf, path)?;
            }
        }
        Ok(())
    }

    pub fn decode(mut buf: &[u8]) -> Result<Self, ProtocolError> {
        if buf.is_empty() {
            return Err(ProtocolError::EmptyPacket);
        }
        let msg_type = buf.get_u8();
        match msg_type {
            MSG_TYPE_MOUSE_MOVE => {
                if buf.len() < 4 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 4,
                        actual: buf.len(),
                    });
                }
                let dx = buf.get_i16_le();
                let dy = buf.get_i16_le();
                Ok(Self::MouseMove { dx, dy })
            }
            MSG_TYPE_MOUSE_BUTTON => {
                if buf.len() < 2 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 2,
                        actual: buf.len(),
                    });
                }
                let button = MouseButtonKind::try_from(buf.get_u8())?;
                let pressed = buf.get_u8() != 0;
                Ok(Self::MouseButton { button, pressed })
            }
            MSG_TYPE_SCROLL => {
                if buf.len() < 2 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 2,
                        actual: buf.len(),
                    });
                }
                let delta = buf.get_i16_le();
                Ok(Self::Scroll { delta })
            }
            MSG_TYPE_KEY_PRESS => {
                if buf.len() < 3 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 3,
                        actual: buf.len(),
                    });
                }
                let keycode = buf.get_u16_le();
                let mods = buf.get_u8();
                Ok(Self::KeyPress { keycode, mods })
            }
            MSG_TYPE_KEY_RELEASE => {
                if buf.len() < 3 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 3,
                        actual: buf.len(),
                    });
                }
                let keycode = buf.get_u16_le();
                let mods = buf.get_u8();
                Ok(Self::KeyRelease { keycode, mods })
            }
            MSG_TYPE_TEXT_INPUT => {
                if buf.len() < 2 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 2,
                        actual: buf.len(),
                    });
                }
                let len = buf.get_u16_le() as usize;
                if buf.len() < len {
                    return Err(ProtocolError::BufferTooShort {
                        expected: len,
                        actual: buf.len(),
                    });
                }
                let text = String::from_utf8(buf[..len].to_vec())?;
                Ok(Self::TextInput(text))
            }
            MSG_TYPE_MEDIA_CMD => {
                if buf.is_empty() {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 1,
                        actual: 0,
                    });
                }
                let action = MediaAction::try_from(buf.get_u8())?;
                Ok(Self::MediaCmd(action))
            }
            MSG_TYPE_VOLUME_CMD => {
                if buf.is_empty() {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 1,
                        actual: 0,
                    });
                }
                let direction = VolumeDirection::try_from(buf.get_u8())?;
                Ok(Self::VolumeCmd(direction))
            }
            MSG_TYPE_LOCK_SCREEN => Ok(Self::LockScreen),
            MSG_TYPE_CLIPBOARD_GET => Ok(Self::ClipboardGet),
            MSG_TYPE_CLIPBOARD_SET => {
                if buf.len() < 2 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 2,
                        actual: buf.len(),
                    });
                }
                let len = buf.get_u16_le() as usize;
                if buf.len() < len {
                    return Err(ProtocolError::BufferTooShort {
                        expected: len,
                        actual: buf.len(),
                    });
                }
                let text = String::from_utf8(buf[..len].to_vec())?;
                Ok(Self::ClipboardSet(text))
            }
            MSG_TYPE_LAUNCH_ACTION => {
                if buf.is_empty() {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 1,
                        actual: 0,
                    });
                }
                let action = SystemAction::try_from(buf.get_u8())?;
                Ok(Self::LaunchAction(action))
            }
            MSG_TYPE_NOW_PLAYING_Q => Ok(Self::NowPlayingQuery),
            MSG_TYPE_HOST_INFO_Q => Ok(Self::HostInfoQuery),
            MSG_TYPE_SCREEN_WATCH => {
                need(buf, 4)?;
                Ok(Self::ScreenWatch {
                    max_width: buf.get_u16_le(),
                    monitor: buf.get_u8(),
                    view: buf.get_u8(),
                })
            }
            MSG_TYPE_SCREEN_STOP => Ok(Self::ScreenStop),
            MSG_TYPE_SCREEN_ACK => {
                need(buf, 5)?;
                Ok(Self::ScreenAck {
                    stream: buf.get_u8(),
                    highest: buf.get_u32_le(),
                    received: buf[..buf.len().min(MAX_ACK_BYTES)].to_vec(),
                })
            }
            MSG_TYPE_SCREEN_POINTER => {
                need(buf, 7)?;
                Ok(Self::ScreenPointer {
                    monitor: buf.get_u8(),
                    x: buf.get_u16_le(),
                    y: buf.get_u16_le(),
                    action: PointerAction::decode(buf.get_u8(), buf.get_u8())?,
                })
            }
            MSG_TYPE_FILES_LIST => {
                need(buf, 3)?;
                Ok(Self::FilesList {
                    request: buf.get_u8(),
                    offset: buf.get_u16_le(),
                    path: get_text(&mut buf)?,
                })
            }
            MSG_TYPE_FILE_OPEN => {
                need(buf, 1)?;
                Ok(Self::FileOpen {
                    request: buf.get_u8(),
                    path: get_text(&mut buf)?,
                })
            }
            other => Err(ProtocolError::UnknownMessageType(other)),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum ServerMessage {
    ClipboardData(String),
    NowPlaying(NowPlayingState),
    HostInfo(HostInfo),
    ScreenInfo(ScreenInfo),
    ScreenTile(ScreenTile),
    ScreenCursor(ScreenCursor),
    /// The computer is about to sleep. Anything sent to it from now on might wake it.
    GoingToSleep,
    /// Part of what is in a folder.
    FilesPage {
        request: u8,
        status: FileStatus,
        /// The number of the first entry here, and how many there are in all.
        offset: u16,
        total: u16,
        entries: Vec<FileEntry>,
    },
    FileOpened {
        request: u8,
        status: FileStatus,
    },
}

impl ServerMessage {
    pub fn encode(&self, buf: &mut BytesMut) -> Result<(), ProtocolError> {
        match self {
            Self::ClipboardData(text) => {
                let bytes = text.as_bytes();
                if bytes.len() > u16::MAX as usize {
                    return Err(ProtocolError::PayloadTooLarge {
                        size: bytes.len(),
                        max: u16::MAX as usize,
                    });
                }
                buf.put_u8(MSG_TYPE_CLIPBOARD_DATA);
                buf.put_u16_le(bytes.len() as u16);
                buf.put_slice(bytes);
                Ok(())
            }
            Self::NowPlaying(state) => {
                buf.put_u8(MSG_TYPE_NOW_PLAYING);
                let mut flags: u8 = 0;
                if state.is_playing {
                    flags |= 0x01;
                }
                if state.title.is_some() {
                    flags |= 0x02;
                }
                if state.artist.is_some() {
                    flags |= 0x04;
                }
                if state.album.is_some() {
                    flags |= 0x08;
                }
                if state.source_app.is_some() {
                    flags |= 0x10;
                }
                buf.put_u8(flags);
                buf.put_i64_le(state.position_ms.unwrap_or(-1));
                buf.put_i64_le(state.duration_ms.unwrap_or(-1));

                let encode_str = |b: &mut BytesMut, s: &Option<String>| {
                    if let Some(str_val) = s {
                        if str_val.is_empty() {
                            b.put_u8(0);
                        } else {
                            let mut end = str_val.len().min(255);
                            while !str_val.is_char_boundary(end) {
                                end -= 1;
                            }
                            b.put_u8(end as u8);
                            b.put_slice(&str_val.as_bytes()[..end]);
                        }
                    } else {
                        b.put_u8(0);
                    }
                };

                encode_str(buf, &state.title);
                encode_str(buf, &state.artist);
                encode_str(buf, &state.album);
                encode_str(buf, &state.source_app);
                Ok(())
            }
            Self::HostInfo(info) => {
                buf.put_u8(MSG_TYPE_HOST_INFO);
                buf.put_u8(info.os as u8);
                buf.put_u8(info.capabilities);
                buf.put_u8(info.version.0);
                buf.put_u8(info.version.1);
                buf.put_u8(info.version.2);
                let wake = &info.wake[..info.wake.len().min(MAX_WAKE_ADDRESSES)];
                buf.put_u8(wake.len() as u8);
                for address in wake {
                    buf.put_slice(address);
                }
                Ok(())
            }
            Self::ScreenInfo(info) => {
                buf.put_u8(MSG_TYPE_SCREEN_INFO);
                buf.put_u8(info.stream);
                buf.put_u8(info.state as u8);
                buf.put_u16_le(info.width);
                buf.put_u16_le(info.height);
                buf.put_u16_le(info.tile);
                buf.put_u8(info.monitor);
                buf.put_u8(info.monitors);
                Ok(())
            }
            Self::ScreenTile(tile) => {
                buf.put_u8(MSG_TYPE_SCREEN_TILE);
                buf.put_u8(tile.stream);
                buf.put_u32_le(tile.seq);
                buf.put_u16_le(tile.tile);
                buf.put_u16_le(tile.version);
                buf.put_u8(tile.part);
                buf.put_u8(tile.parts);
                buf.put_slice(&tile.data);
                Ok(())
            }
            Self::ScreenCursor(cursor) => {
                buf.put_u8(MSG_TYPE_SCREEN_CURSOR);
                buf.put_u8(cursor.stream);
                buf.put_u8(cursor.visible.into());
                buf.put_u16_le(cursor.x);
                buf.put_u16_le(cursor.y);
                Ok(())
            }
            Self::GoingToSleep => {
                buf.put_u8(MSG_TYPE_GOING_TO_SLEEP);
                Ok(())
            }
            Self::FilesPage {
                request,
                status,
                offset,
                total,
                entries,
            } => {
                buf.put_u8(MSG_TYPE_FILES_PAGE);
                buf.put_u8(*request);
                buf.put_u8(*status as u8);
                buf.put_u16_le(*offset);
                buf.put_u16_le(*total);
                for entry in entries {
                    buf.put_u8(entry.kind as u8);
                    buf.put_u64_le(entry.size.unwrap_or(u64::MAX));
                    put_text(buf, &entry.name)?;
                    put_text(buf, entry.path.as_deref().unwrap_or_default())?;
                }
                Ok(())
            }
            Self::FileOpened { request, status } => {
                buf.put_u8(MSG_TYPE_FILE_OPENED);
                buf.put_u8(*request);
                buf.put_u8(*status as u8);
                Ok(())
            }
        }
    }

    pub fn decode(mut buf: &[u8]) -> Result<Self, ProtocolError> {
        if buf.is_empty() {
            return Err(ProtocolError::EmptyPacket);
        }
        let msg_type = buf.get_u8();
        match msg_type {
            MSG_TYPE_CLIPBOARD_DATA => {
                if buf.len() < 2 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 2,
                        actual: buf.len(),
                    });
                }
                let len = buf.get_u16_le() as usize;
                if buf.len() < len {
                    return Err(ProtocolError::BufferTooShort {
                        expected: len,
                        actual: buf.len(),
                    });
                }
                let text = String::from_utf8(buf[..len].to_vec())?;
                Ok(Self::ClipboardData(text))
            }
            MSG_TYPE_NOW_PLAYING => {
                if buf.len() < 17 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 17,
                        actual: buf.len(),
                    });
                }
                let flags = buf.get_u8();
                let is_playing = (flags & 0x01) != 0;
                let title_present = (flags & 0x02) != 0;
                let artist_present = (flags & 0x04) != 0;
                let album_present = (flags & 0x08) != 0;
                let source_app_present = (flags & 0x10) != 0;
                let pos = buf.get_i64_le();
                let dur = buf.get_i64_le();

                let read_str =
                    |b: &mut &[u8], present: bool| -> Result<Option<String>, ProtocolError> {
                        if b.is_empty() {
                            return Ok(if present { Some(String::new()) } else { None });
                        }
                        let l = b.get_u8() as usize;
                        if l == 0 {
                            return Ok(if present { Some(String::new()) } else { None });
                        }
                        if b.len() < l {
                            return Err(ProtocolError::BufferTooShort {
                                expected: l,
                                actual: b.len(),
                            });
                        }
                        let s = String::from_utf8(b[..l].to_vec())?;
                        b.advance(l);
                        Ok(Some(s))
                    };

                let title = read_str(&mut buf, title_present)?;
                let artist = read_str(&mut buf, artist_present)?;
                let album = read_str(&mut buf, album_present)?;
                let source_app = read_str(&mut buf, source_app_present)?;

                Ok(Self::NowPlaying(NowPlayingState {
                    is_playing,
                    position_ms: if pos >= 0 { Some(pos) } else { None },
                    duration_ms: if dur >= 0 { Some(dur) } else { None },
                    title,
                    artist,
                    album,
                    source_app,
                }))
            }
            MSG_TYPE_HOST_INFO => {
                // Later versions may append fields; read what we know and ignore the rest.
                if buf.len() < 5 {
                    return Err(ProtocolError::BufferTooShort {
                        expected: 5,
                        actual: buf.len(),
                    });
                }
                let os = HostOs::from(buf.get_u8());
                let capabilities = buf.get_u8();
                let version = (buf.get_u8(), buf.get_u8(), buf.get_u8());
                // Earlier servers stop here. A list that was cut short is read as far as it goes.
                let count = if buf.is_empty() { 0 } else { buf.get_u8() };
                let wake = buf
                    .as_chunks::<{ size_of::<MacAddress>() }>()
                    .0
                    .iter()
                    .take(usize::from(count).min(MAX_WAKE_ADDRESSES))
                    .copied()
                    .collect();
                Ok(Self::HostInfo(HostInfo {
                    os,
                    capabilities,
                    version,
                    wake,
                }))
            }
            MSG_TYPE_SCREEN_INFO => {
                need(buf, 10)?;
                Ok(Self::ScreenInfo(ScreenInfo {
                    stream: buf.get_u8(),
                    state: buf.get_u8().try_into()?,
                    width: buf.get_u16_le(),
                    height: buf.get_u16_le(),
                    tile: buf.get_u16_le(),
                    monitor: buf.get_u8(),
                    monitors: buf.get_u8(),
                }))
            }
            MSG_TYPE_SCREEN_TILE => {
                need(buf, 11)?;
                Ok(Self::ScreenTile(ScreenTile {
                    stream: buf.get_u8(),
                    seq: buf.get_u32_le(),
                    tile: buf.get_u16_le(),
                    version: buf.get_u16_le(),
                    part: buf.get_u8(),
                    parts: buf.get_u8(),
                    data: buf.to_vec(),
                }))
            }
            MSG_TYPE_SCREEN_CURSOR => {
                need(buf, 6)?;
                Ok(Self::ScreenCursor(ScreenCursor {
                    stream: buf.get_u8(),
                    visible: buf.get_u8() != 0,
                    x: buf.get_u16_le(),
                    y: buf.get_u16_le(),
                }))
            }
            MSG_TYPE_GOING_TO_SLEEP => Ok(Self::GoingToSleep),
            MSG_TYPE_FILES_PAGE => {
                need(buf, 6)?;
                let request = buf.get_u8();
                let status = buf.get_u8().into();
                let (offset, total) = (buf.get_u16_le(), buf.get_u16_le());
                let mut entries = Vec::new();
                while !buf.is_empty() {
                    need(buf, 9)?;
                    let kind = buf.get_u8().try_into()?;
                    let size = Some(buf.get_u64_le()).filter(|size| *size != u64::MAX);
                    entries.push(FileEntry {
                        kind,
                        size,
                        name: get_text(&mut buf)?,
                        path: Some(get_text(&mut buf)?).filter(|path| !path.is_empty()),
                    });
                }
                Ok(Self::FilesPage {
                    request,
                    status,
                    offset,
                    total,
                    entries,
                })
            }
            MSG_TYPE_FILE_OPENED => {
                need(buf, 2)?;
                Ok(Self::FileOpened {
                    request: buf.get_u8(),
                    status: buf.get_u8().into(),
                })
            }
            other => Err(ProtocolError::UnknownMessageType(other)),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn file_messages_survive_the_trip_and_have_the_layout_the_app_reads() {
        let sent = [
            (
                ClientMessage::FilesList {
                    request: 7,
                    offset: 0x0102,
                    path: "C:\\é".into(),
                },
                vec![0x17, 7, 2, 1, 5, 0, b'C', b':', b'\\', 0xC3, 0xA9],
            ),
            (
                ClientMessage::FileOpen {
                    request: 8,
                    path: "D:\\a".into(),
                },
                vec![0x18, 8, 4, 0, b'D', b':', b'\\', b'a'],
            ),
            (
                ClientMessage::LaunchAction(SystemAction::CloseWindow),
                vec![0x10, 6],
            ),
            (
                ClientMessage::LaunchAction(SystemAction::Sleep),
                vec![0x10, 7],
            ),
            (
                ClientMessage::LaunchAction(SystemAction::Hibernate),
                vec![0x10, 8],
            ),
            (
                ClientMessage::LaunchAction(SystemAction::Restart),
                vec![0x10, 9],
            ),
            (
                ClientMessage::LaunchAction(SystemAction::ShutDown),
                vec![0x10, 10],
            ),
        ];
        for (message, bytes) in sent {
            let mut buf = BytesMut::new();
            message.encode(&mut buf).unwrap();
            assert_eq!(buf.to_vec(), bytes, "{message:?}");
            assert_eq!(ClientMessage::decode(&bytes).unwrap(), message);
        }

        let movie = FileEntry {
            kind: FileKind::File,
            name: "a.mkv".into(),
            size: Some(258),
            path: None,
        };
        let desktop = FileEntry {
            kind: FileKind::Place,
            name: "D".into(),
            size: None,
            path: Some("C:\\D".into()),
        };
        let sent = [
            (ServerMessage::GoingToSleep, vec![0x86]),
            (
                ServerMessage::FileOpened {
                    request: 8,
                    status: FileStatus::NothingOpensIt,
                },
                vec![0x88, 8, 4],
            ),
            (
                ServerMessage::FilesPage {
                    request: 7,
                    status: FileStatus::Done,
                    offset: 1,
                    total: 3,
                    entries: vec![movie, desktop],
                },
                [
                    &[0x87, 7, 0, 1, 0, 3, 0][..],
                    &[1, 2, 1, 0, 0, 0, 0, 0, 0, 5, 0],
                    b"a.mkv",
                    &[0, 0],
                    &[3, 255, 255, 255, 255, 255, 255, 255, 255, 1, 0, b'D'],
                    &[4, 0, b'C', b':', b'\\', b'D'],
                ]
                .concat(),
            ),
        ];
        for (message, bytes) in sent {
            let mut buf = BytesMut::new();
            message.encode(&mut buf).unwrap();
            assert_eq!(buf.to_vec(), bytes, "{message:?}");
            assert_eq!(ServerMessage::decode(&bytes).unwrap(), message);
        }
    }

    #[test]
    fn an_entry_knows_how_long_it_is_and_a_page_that_was_cut_short_is_refused() {
        let entry = FileEntry {
            kind: FileKind::Folder,
            name: "Фото".into(),
            size: Some(2),
            path: Some("C:\\x".into()),
        };
        let page = ServerMessage::FilesPage {
            request: 0,
            status: FileStatus::Done,
            offset: 0,
            total: 1,
            entries: vec![entry.clone()],
        };
        let mut buf = BytesMut::new();
        page.encode(&mut buf).unwrap();
        assert_eq!(buf.len(), 7 + entry.encoded_len());
        for length in 8..buf.len() {
            assert!(ServerMessage::decode(&buf[..length]).is_err(), "{length}");
        }
        assert_eq!(FileStatus::from(200), FileStatus::Failed);
    }

    #[test]
    fn screen_messages_survive_the_trip_and_have_the_layout_the_app_reads() {
        let sent = [
            (
                ClientMessage::ScreenWatch {
                    max_width: 1920,
                    monitor: 1,
                    view: 9,
                },
                vec![0x13, 0x80, 0x07, 1, 9],
            ),
            (ClientMessage::ScreenStop, vec![0x14]),
            (
                ClientMessage::ScreenAck {
                    stream: 3,
                    highest: 0x0102_0304,
                    received: vec![0xFF, 0x01],
                },
                vec![0x15, 3, 4, 3, 2, 1, 0xFF, 0x01],
            ),
            (
                ClientMessage::ScreenPointer {
                    monitor: 0,
                    x: 0x1234,
                    y: 0xABCD,
                    action: PointerAction::Click(MouseButtonKind::Right),
                },
                vec![0x16, 0, 0x34, 0x12, 0xCD, 0xAB, 3, 1],
            ),
        ];
        for (message, bytes) in sent {
            let mut buf = BytesMut::new();
            message.encode(&mut buf).unwrap();
            assert_eq!(buf[..], bytes[..]);
            assert_eq!(ClientMessage::decode(&buf).unwrap(), message);
        }

        let answered = [
            (
                ServerMessage::ScreenInfo(ScreenInfo {
                    stream: 7,
                    state: ScreenState::Locked,
                    width: 1920,
                    height: 1080,
                    tile: 192,
                    monitor: 1,
                    monitors: 2,
                }),
                vec![0x83, 7, 1, 0x80, 0x07, 0x38, 0x04, 192, 0, 1, 2],
            ),
            (
                ServerMessage::ScreenTile(ScreenTile {
                    stream: 7,
                    seq: 0x0102_0304,
                    tile: 0x0506,
                    version: 0x0708,
                    part: 9,
                    parts: 10,
                    data: vec![0xFF, 0xD8],
                }),
                vec![0x84, 7, 4, 3, 2, 1, 6, 5, 8, 7, 9, 10, 0xFF, 0xD8],
            ),
            (
                ServerMessage::ScreenCursor(ScreenCursor {
                    stream: 7,
                    visible: true,
                    x: 0x1234,
                    y: 0xABCD,
                }),
                vec![0x85, 7, 1, 0x34, 0x12, 0xCD, 0xAB],
            ),
        ];
        for (message, bytes) in answered {
            let mut buf = BytesMut::new();
            message.encode(&mut buf).unwrap();
            assert_eq!(buf[..], bytes[..]);
            assert_eq!(ServerMessage::decode(&buf).unwrap(), message);
        }
    }

    #[test]
    fn screen_messages_that_are_cut_short_or_senseless_are_refused() {
        for whole in [
            vec![0x13, 1, 2, 3, 4],
            vec![0x15, 1, 2, 3, 4, 5],
            vec![0x16, 0, 1, 2, 3, 4, 3, 1],
        ] {
            assert!(ClientMessage::decode(&whole).is_ok());
            for cut in 1..whole.len() {
                assert!(
                    ClientMessage::decode(&whole[..cut]).is_err(),
                    "{whole:?} {cut}"
                );
            }
        }
        assert!(ClientMessage::decode(&[0x16, 0, 1, 2, 3, 4, 9, 0]).is_err());
        assert!(ClientMessage::decode(&[0x16, 0, 1, 2, 3, 4, 1, 9]).is_err());
        assert!(ServerMessage::decode(&[0x83, 0, 9, 0, 0, 0, 0, 0, 0, 0, 0]).is_err());
        // However long an acknowledgement claims to be, only so much of it is kept.
        let mut long = vec![0x15, 1, 2, 3, 4, 5];
        long.extend([0xFF; 500]);
        let ClientMessage::ScreenAck { received, .. } = ClientMessage::decode(&long).unwrap()
        else {
            panic!()
        };
        assert_eq!(received.len(), MAX_ACK_BYTES);
    }

    #[test]
    fn test_mouse_move_roundtrip() {
        let original = ClientMessage::MouseMove { dx: -125, dy: 450 };
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_mouse_button_roundtrip() {
        let original = ClientMessage::MouseButton {
            button: MouseButtonKind::Right,
            pressed: true,
        };
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_scroll_roundtrip() {
        let original = ClientMessage::Scroll { delta: -120 };
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_key_press_and_release_roundtrip() {
        let press = ClientMessage::KeyPress {
            keycode: 0x41,
            mods: modifiers::LCTRL | modifiers::LSHIFT,
        };
        let mut buf = BytesMut::new();
        press.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(press, decoded);

        let release = ClientMessage::KeyRelease {
            keycode: 0x41,
            mods: 0,
        };
        buf.clear();
        release.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(release, decoded);
    }

    #[test]
    fn test_text_input_roundtrip() {
        let original = ClientMessage::TextInput("Hello Remosa v2! \u{1F680}".into());
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ClientMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_payload_too_large_rejected() {
        let huge_text = "a".repeat(70000);
        let msg = ClientMessage::TextInput(huge_text);
        let mut buf = BytesMut::new();
        assert!(matches!(
            msg.encode(&mut buf),
            Err(ProtocolError::PayloadTooLarge { .. })
        ));
    }

    #[test]
    fn test_all_control_messages_roundtrip() {
        let msgs = [
            ClientMessage::MediaCmd(MediaAction::PlayPause),
            ClientMessage::VolumeCmd(VolumeDirection::Up),
            ClientMessage::LockScreen,
            ClientMessage::ClipboardGet,
            ClientMessage::ClipboardSet("Copy text".into()),
            ClientMessage::LaunchAction(SystemAction::TaskView),
            ClientMessage::NowPlayingQuery,
        ];
        for msg in msgs {
            let mut buf = BytesMut::new();
            msg.encode(&mut buf).unwrap();
            let decoded = ClientMessage::decode(&buf).unwrap();
            assert_eq!(msg, decoded);
        }
    }

    #[test]
    fn host_info_query_roundtrip() {
        let mut buf = BytesMut::new();
        ClientMessage::HostInfoQuery.encode(&mut buf).unwrap();
        assert_eq!(&buf[..], &[MSG_TYPE_HOST_INFO_Q]);
        assert_eq!(
            ClientMessage::decode(&buf).unwrap(),
            ClientMessage::HostInfoQuery
        );
    }

    #[test]
    fn host_info_roundtrip_and_wire_layout() {
        let info = HostInfo {
            os: HostOs::Windows,
            capabilities: capabilities::CLIPBOARD,
            version: (2, 1, 7),
            wake: vec![[0xA0, 1, 2, 3, 4, 5], [0xB0, 6, 7, 8, 9, 10]],
        };
        let mut buf = BytesMut::new();
        ServerMessage::HostInfo(info.clone())
            .encode(&mut buf)
            .unwrap();
        // [type][os][caps][major][minor][patch][number of cards]([card])*
        assert_eq!(
            &buf[..],
            &[0x82, 1, 0x02, 2, 1, 7, 2, 0xA0, 1, 2, 3, 4, 5, 0xB0, 6, 7, 8, 9, 10]
        );
        assert_eq!(
            ServerMessage::decode(&buf).unwrap(),
            ServerMessage::HostInfo(info.clone())
        );
        assert!(info.supports(capabilities::CLIPBOARD));
        assert!(!info.supports(capabilities::NOW_PLAYING));
    }

    #[test]
    fn host_info_names_no_more_network_cards_than_fit() {
        let info = HostInfo {
            wake: vec![[1; 6]; 9],
            ..HostInfo::default()
        };
        let mut buf = BytesMut::new();
        ServerMessage::HostInfo(info).encode(&mut buf).unwrap();
        let ServerMessage::HostInfo(read) = ServerMessage::decode(&buf).unwrap() else {
            panic!("expected host info");
        };
        assert_eq!(read.wake.len(), MAX_WAKE_ADDRESSES);
    }

    #[test]
    fn host_info_from_a_server_that_names_no_network_cards_or_is_cut_short() {
        for (tail, wake) in [
            (&[][..], vec![]),
            (&[0], vec![]),
            (&[2, 1, 2, 3, 4, 5, 6, 7], vec![[1, 2, 3, 4, 5, 6]]),
        ] {
            let mut bytes = vec![MSG_TYPE_HOST_INFO, 1, 0, 2, 0, 1];
            bytes.extend_from_slice(tail);
            let ServerMessage::HostInfo(info) = ServerMessage::decode(&bytes).unwrap() else {
                panic!("expected host info");
            };
            assert_eq!(info.wake, wake);
        }
    }

    #[test]
    fn host_info_tolerates_extra_trailing_fields_from_newer_servers() {
        let bytes = [MSG_TYPE_HOST_INFO, 1, 0x03, 3, 0, 0, 0, 0xBB, 0xCC];
        let ServerMessage::HostInfo(info) = ServerMessage::decode(&bytes).unwrap() else {
            panic!("expected host info");
        };
        assert_eq!(info.os, HostOs::Windows);
        assert_eq!(info.version, (3, 0, 0));
        assert!(info.wake.is_empty());
        assert!(info.supports(capabilities::NOW_PLAYING) && info.supports(capabilities::CLIPBOARD));
    }

    #[test]
    fn host_info_with_an_unknown_os_decodes_as_unknown_instead_of_failing() {
        let ServerMessage::HostInfo(info) =
            ServerMessage::decode(&[MSG_TYPE_HOST_INFO, 200, 0, 1, 2, 3]).unwrap()
        else {
            panic!("expected host info");
        };
        assert_eq!(info.os, HostOs::Unknown);
        assert_eq!(HostOs::from(0), HostOs::Unknown);
        assert_eq!(HostOs::from(1), HostOs::Windows);
        // What the macOS and Linux servers of Remosa 2.0 called themselves.
        assert_eq!(HostOs::from(2), HostOs::Unknown);
        assert_eq!(HostOs::from(3), HostOs::Unknown);
    }

    #[test]
    fn truncated_host_info_is_rejected() {
        for len in 1..6 {
            let bytes = &[MSG_TYPE_HOST_INFO, 1, 0, 1, 2, 3][..len];
            assert!(
                matches!(
                    ServerMessage::decode(bytes),
                    Err(ProtocolError::BufferTooShort { .. })
                ),
                "len {len}"
            );
        }
    }

    #[test]
    fn test_clipboard_data_roundtrip() {
        let original = ServerMessage::ClipboardData("Sync clipboard data \u{1F4CB}".into());
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ServerMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_now_playing_roundtrip() {
        let original = ServerMessage::NowPlaying(NowPlayingState {
            is_playing: true,
            position_ms: Some(42000),
            duration_ms: Some(180000),
            title: Some("Song Title".into()),
            artist: Some("Artist Name".into()),
            album: Some("Album Name".into()),
            source_app: Some("Spotify".into()),
        });
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let decoded = ServerMessage::decode(&buf).unwrap();
        assert_eq!(original, decoded);
    }

    #[test]
    fn test_now_playing_some_empty_string_roundtrip() {
        let original = ServerMessage::NowPlaying(NowPlayingState {
            is_playing: false,
            position_ms: None,
            duration_ms: None,
            title: Some("".into()),
            artist: None,
            album: Some("".into()),
            source_app: None,
        });
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let ServerMessage::NowPlaying(decoded) = ServerMessage::decode(&buf).unwrap() else {
            panic!("expected NowPlaying");
        };
        assert_eq!(decoded.title, Some("".to_string()));
        assert_eq!(decoded.artist, None);
        assert_eq!(decoded.album, Some("".to_string()));
        assert_eq!(decoded.source_app, None);
    }

    #[test]
    fn test_korean_now_playing_truncation_preserves_utf8() {
        // "a" followed by 100 Korean characters (3 bytes each = 301 bytes)
        let long_korean = format!("a{}", "\u{AC00}".repeat(100));
        let original = ServerMessage::NowPlaying(NowPlayingState {
            is_playing: true,
            position_ms: Some(1000),
            duration_ms: Some(2000),
            title: Some(long_korean),
            artist: Some("Artist".into()),
            album: None,
            source_app: None,
        });
        let mut buf = BytesMut::new();
        original.encode(&mut buf).unwrap();
        let ServerMessage::NowPlaying(decoded) = ServerMessage::decode(&buf).unwrap() else {
            panic!("expected NowPlaying");
        };
        let decoded_title = decoded.title.unwrap();
        assert!(decoded_title.len() <= 255);
        assert!(decoded_title.starts_with('a'));
        // Verify valid UTF-8 character boundary: string does not contain broken sequences
        assert!(decoded_title.chars().all(|c| c == 'a' || c == '\u{AC00}'));
    }
}
