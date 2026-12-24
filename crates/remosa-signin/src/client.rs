//! The tray program's side: a connection to the service, if there is one, that is made again whenever it breaks.

use crate::messages::Messages;
use crate::policy;
use crate::store::Share;
use crate::wire::{self, Request, Status, WIRE_VERSION};
use remosa_platform::{pipe, InputBackend, PlatformError};
use remosa_protocol::ClientMessage;
use std::io;
use std::os::windows::io::{AsHandle, BorrowedHandle, IntoRawHandle};
use std::sync::Arc;
use std::time::Duration;
use tokio::net::windows::named_pipe::NamedPipeClient;
use tokio::sync::{mpsc, watch, Notify};
use tracing::{info, warn};

/// How long to wait before trying again.
const RETRY: Duration = Duration::from_secs(3);

/// How long the service has to answer.
const PATIENCE: Duration = Duration::from_secs(3);

const QUEUE: usize = 1024;

/// How things are with the service.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum State {
    /// Not asked yet.
    Unknown,
    NotInstalled,
    /// It is installed and does not answer, and why.
    Unreachable(String),
    /// It is there. `usable` is whether it speaks the same version of the pipe's language.
    Connected {
        release: String,
        usable: bool,
    },
}

/// The service, as the client needs it.
pub trait Service: Send + Sync + 'static {
    fn is_installed(&self) -> bool;
    /// Whether the pipe this is an open end of was made by the service, and not by a program that took its name to
    /// be handed what people type.
    fn made(&self, pipe: BorrowedHandle<'_>) -> bool;
}

/// The connection. Cloning it gives another handle to the same one.
#[derive(Clone)]
pub struct Link {
    state: watch::Receiver<State>,
    input: mpsc::Sender<ClientMessage>,
    share: watch::Sender<Option<Share>>,
    look: Arc<Notify>,
}

impl Link {
    /// Starts connecting to the service's `pipe`, on the runtime this is called in.
    pub fn start(pipe: String, service: Arc<dyn Service>) -> Self {
        let (state_tx, state) = watch::channel(State::Unknown);
        let (input, input_rx) = mpsc::channel(QUEUE);
        let (share, share_rx) = watch::channel(None);
        let look = Arc::new(Notify::new());
        let worker = Worker {
            pipe,
            service,
            state: state_tx,
            input: input_rx,
            share: share_rx,
            look: Arc::clone(&look),
        };
        tokio::spawn(worker.run());
        Self {
            state,
            input,
            share,
            look,
        }
    }

    pub fn state(&self) -> State {
        self.state.borrow().clone()
    }

    /// Looks at once whether the service is there, after it was installed or removed.
    pub fn look_again(&self) {
        self.look.notify_one();
    }

    /// Waits until it is known whether the service is there, but not for longer than `patience`.
    pub async fn settled(&self, patience: Duration) -> State {
        let mut state = self.state.clone();
        let _ =
            tokio::time::timeout(patience, state.wait_for(|state| *state != State::Unknown)).await;
        self.state()
    }

    /// Gives the service what it needs before anybody has signed in, now if it is there and as soon as it is if not.
    /// Giving it the same again does nothing.
    pub fn share(&self, share: Share) {
        self.share.send_if_modified(|known| {
            let new = known.as_ref() != Some(&share);
            if new {
                *known = Some(share);
            }
            new
        });
    }

    /// Hands `message` to the service. `false` if it is not there to take it.
    fn type_message(&self, message: ClientMessage) -> bool {
        policy::may_type(&message)
            && matches!(&*self.state.borrow(), State::Connected { usable: true, .. })
            && self.input.try_send(message).is_ok()
    }

    /// `direct`, with what Windows does not let it type handed to the service.
    pub fn behind(&self, mut direct: Box<dyn InputBackend>) -> Box<dyn InputBackend> {
        let link = self.clone();
        Box::new(Messages {
            name: direct.name(),
            to: move |message| match remosa_server::input::apply(direct.as_mut(), &message) {
                Some(Err(PlatformError::SecureDesktop)) if link.type_message(message) => Ok(()),
                Some(outcome) => outcome,
                None => Ok(()),
            },
        })
    }
}

struct Worker {
    pipe: String,
    service: Arc<dyn Service>,
    state: watch::Sender<State>,
    input: mpsc::Receiver<ClientMessage>,
    share: watch::Receiver<Option<Share>>,
    look: Arc<Notify>,
}

impl Worker {
    /// Until every handle to the link is gone.
    async fn run(mut self) {
        while !self.input.is_closed() {
            if self.service.is_installed() {
                if let Err(error) = self.connection().await {
                    let now = State::Unreachable(error.to_string());
                    if self.set(now) {
                        warn!("the sign-in screen service: {error}");
                    }
                }
            } else {
                self.set(State::NotInstalled);
            }
            tokio::select! {
                () = tokio::time::sleep(RETRY) => {}
                () = self.look.notified() => {}
            }
        }
    }

    /// Whether that is news.
    fn set(&self, new: State) -> bool {
        self.state.send_if_modified(|state| {
            let changed = *state != new;
            *state = new;
            changed
        })
    }

    async fn connection(&mut self) -> io::Result<()> {
        let mut pipe = self.open()?;
        let hello = async {
            wire::write(&mut pipe, &Request::Hello(WIRE_VERSION).encode()?).await?;
            Status::read(&mut pipe).await
        };
        let status = tokio::time::timeout(PATIENCE, hello)
            .await
            .map_err(|_| io::Error::from(io::ErrorKind::TimedOut))??;
        let usable = status.wire == WIRE_VERSION;
        info!(
            "connected to the sign-in screen service {}{}",
            status.release,
            if usable {
                ""
            } else {
                ", which is too old or too new to use"
            }
        );

        // Typed while there was no connection: too late now.
        while self.input.try_recv().is_ok() {}
        self.share.mark_changed();
        self.set(State::Connected {
            release: status.release,
            usable,
        });

        let mut unexpected = [0u8; 64];
        loop {
            let frame = tokio::select! {
                message = self.input.recv() => match message {
                    Some(message) => Request::Input(message).encode(),
                    None => return Ok(()),
                },
                changed = self.share.changed() => {
                    if changed.is_err() {
                        return Ok(());
                    }
                    match &*self.share.borrow_and_update() {
                        Some(share) => Request::Share(share.clone()).encode(),
                        None => continue,
                    }
                }
                // The service says nothing after its status, so this is how its end is noticed.
                read = tokio::io::AsyncReadExt::read(&mut pipe, &mut unexpected) => match read {
                    Ok(0) => return Err(io::ErrorKind::BrokenPipe.into()),
                    Ok(_) => continue,
                    Err(error) => return Err(error),
                },
            };
            match frame {
                Ok(frame) => wire::write(&mut pipe, &frame).await?,
                Err(error) => warn!("could not pass on input: {error}"),
            }
        }
    }

    fn open(&self) -> io::Result<NamedPipeClient> {
        let file = pipe::open(&self.pipe, true)?;
        if !self.service.made(file.as_handle()) {
            return Err(io::Error::other(
                "another program is using the service's pipe",
            ));
        }
        // SAFETY: the handle is an open pipe made for overlapped use, and nothing else owns it any more.
        unsafe { NamedPipeClient::from_raw_handle(file.into_raw_handle()) }
    }
}
