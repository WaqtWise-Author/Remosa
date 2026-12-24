//! What goes through the pipes: `[length: u32 LE][kind][body]`, the length counting the kind and the body.

use crate::store::Share;
use bytes::BytesMut;
use remosa_protocol::ClientMessage;
use std::io;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

/// The version of what is said here. It changes only when an older service could not follow a newer tray program,
/// or the other way round, since bringing the service up to date takes an administrator.
pub const WIRE_VERSION: u8 = 1;

/// More than the longest thing that is said (the longest text a phone can send in one message).
const LONGEST: usize = 128 * 1024;

const HELLO: u8 = 1;
const INPUT: u8 = 2;
const SHARE: u8 = 3;
const STATUS: u8 = 0x81;

/// What is said to the service, and by the service to its helper (which only ever gets `Input`).
#[derive(Debug, Clone, PartialEq)]
pub enum Request {
    /// The first thing a tray program says: which version of this it speaks.
    Hello(u8),
    /// What the phone typed.
    Input(ClientMessage),
    /// What the service needs before anybody has signed in.
    Share(Share),
}

/// What the service answers to [`Request::Hello`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Status {
    pub wire: u8,
    /// The release of Remosa the service is from.
    pub release: String,
}

fn bad(what: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, what)
}

impl Request {
    pub fn encode(&self) -> io::Result<Vec<u8>> {
        let (kind, body) = match self {
            Request::Hello(version) => (HELLO, vec![*version]),
            Request::Input(message) => {
                let mut body = BytesMut::new();
                message
                    .encode(&mut body)
                    .map_err(|error| bad(&error.to_string()))?;
                (INPUT, body.to_vec())
            }
            Request::Share(share) => {
                let mut body = share.identity.to_vec();
                body.extend(share.port.to_le_bytes());
                body.extend(share.phones.iter().flatten());
                (SHARE, body)
            }
        };
        frame(kind, &body)
    }

    fn decode(kind: u8, body: &[u8]) -> io::Result<Self> {
        match kind {
            // Longer is allowed, so that a later version can say more and still be understood this far.
            HELLO => match body {
                [version, ..] => Ok(Request::Hello(*version)),
                [] => Err(bad("an empty hello")),
            },
            INPUT => ClientMessage::decode(body)
                .map(Request::Input)
                .map_err(|error| bad(&error.to_string())),
            SHARE => {
                let (identity, rest) = body
                    .split_first_chunk::<32>()
                    .ok_or_else(|| bad("no identity"))?;
                let (port, phones) = rest
                    .split_first_chunk::<2>()
                    .ok_or_else(|| bad("no port"))?;
                let phones = phones.chunks(32).map(<[u8; 32]>::try_from);
                Ok(Request::Share(Share {
                    identity: *identity,
                    port: u16::from_le_bytes(*port),
                    phones: phones
                        .collect::<Result<_, _>>()
                        .map_err(|_| bad("half a phone's key"))?,
                }))
            }
            _ => Err(bad("a request of an unknown kind")),
        }
    }

    pub async fn read(from: &mut (impl AsyncRead + Unpin)) -> io::Result<Self> {
        let (kind, body) = read_frame(from).await?;
        Self::decode(kind, &body)
    }

    /// [`read`](Self::read) for the helper, which has nothing else to do meanwhile.
    pub fn read_blocking(from: &mut impl io::Read) -> io::Result<Self> {
        let mut length = [0; 4];
        from.read_exact(&mut length)?;
        let mut frame = vec![0; checked_length(length)?];
        from.read_exact(&mut frame)?;
        Self::decode(frame[0], &frame[1..])
    }
}

impl Status {
    pub fn encode(&self) -> io::Result<Vec<u8>> {
        let mut body = vec![self.wire];
        body.extend(self.release.as_bytes());
        frame(STATUS, &body)
    }

    pub async fn read(from: &mut (impl AsyncRead + Unpin)) -> io::Result<Self> {
        match read_frame(from).await? {
            (STATUS, body) if !body.is_empty() => Ok(Self {
                wire: body[0],
                release: String::from_utf8_lossy(&body[1..]).into_owned(),
            }),
            _ => Err(bad("not a status")),
        }
    }
}

pub async fn write(to: &mut (impl AsyncWrite + Unpin), frame: &[u8]) -> io::Result<()> {
    to.write_all(frame).await?;
    to.flush().await
}

fn frame(kind: u8, body: &[u8]) -> io::Result<Vec<u8>> {
    let length = body.len() + 1;
    if length > LONGEST {
        return Err(bad("too long to send"));
    }
    let mut out = Vec::with_capacity(4 + length);
    out.extend((length as u32).to_le_bytes());
    out.push(kind);
    out.extend(body);
    Ok(out)
}

fn checked_length(bytes: [u8; 4]) -> io::Result<usize> {
    match u32::from_le_bytes(bytes) as usize {
        length @ 1..=LONGEST => Ok(length),
        _ => Err(bad("a frame of an impossible length")),
    }
}

async fn read_frame(from: &mut (impl AsyncRead + Unpin)) -> io::Result<(u8, Vec<u8>)> {
    let mut length = [0; 4];
    from.read_exact(&mut length).await?;
    let mut frame = vec![0; checked_length(length)?];
    from.read_exact(&mut frame).await?;
    let body = frame.split_off(1);
    Ok((frame[0], body))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn examples() -> Vec<Request> {
        vec![
            Request::Hello(1),
            Request::Input(ClientMessage::MouseMove { dx: -5, dy: 6 }),
            Request::Input(ClientMessage::TextInput("1234\n".into())),
            Request::Input(ClientMessage::TextInput("x".repeat(60_000))),
            Request::Share(Share {
                identity: [9; 32],
                port: 27631,
                phones: vec![[1; 32], [2; 32]],
            }),
            Request::Share(Share {
                identity: [9; 32],
                port: 1,
                phones: vec![],
            }),
        ]
    }

    #[tokio::test]
    async fn what_is_said_is_what_is_heard() {
        let said: Vec<u8> = examples()
            .iter()
            .flat_map(|request| request.encode().unwrap())
            .collect();
        let mut pipe = said.as_slice();
        for request in examples() {
            assert_eq!(Request::read(&mut pipe).await.unwrap(), request);
        }
        assert!(pipe.is_empty());

        let mut pipe = said.as_slice();
        for request in examples() {
            assert_eq!(Request::read_blocking(&mut pipe).unwrap(), request);
        }

        let status = Status {
            wire: 1,
            release: "2.0.1".into(),
        };
        let bytes = status.encode().unwrap();
        assert_eq!(Status::read(&mut bytes.as_slice()).await.unwrap(), status);
    }

    #[tokio::test]
    async fn nonsense_is_an_error_and_never_a_panic_or_a_huge_allocation() {
        let long = |length: u32| length.to_le_bytes().to_vec();
        let framed = |kind, body: &[u8]| frame(kind, body).unwrap();
        for bytes in [
            vec![],
            vec![1, 0],
            long(0),
            long(u32::MAX),
            long(LONGEST as u32 + 1),
            long(10),
            framed(HELLO, &[]),
            framed(INPUT, &[]),
            framed(INPUT, &[0xEE]),
            framed(SHARE, &[1; 31]),
            framed(SHARE, &[1; 33]),
            framed(SHARE, &[1; 34 + 31]),
            framed(0x7F, &[1]),
            framed(STATUS, &[1]),
        ] {
            assert!(
                Request::read(&mut bytes.as_slice()).await.is_err(),
                "{bytes:?}"
            );
            assert!(Request::read_blocking(&mut bytes.as_slice()).is_err());
        }
    }
}
