//! Shows a phone what is on the screen.
//!
//! One thread reads the monitor, finds what changed, and sends that. It exists only while a phone watches: a phone
//! says so every second, and when it has said nothing for a few, the thread ends.

mod picture;
mod sender;

use picture::{Layout, Quality, TILE};
use remosa_platform::screen::{Monitor, ScreenSource};
use remosa_platform::PlatformError;
use remosa_protocol::{ScreenCursor, ScreenInfo, ScreenState, ServerMessage};
use sender::Sender;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::{mpsc, Mutex};
use std::time::{Duration, Instant};
use tracing::{info, warn};

/// Opens the screen, on the thread that will read it.
pub type ScreenFactory = Box<dyn Fn() -> Box<dyn ScreenSource> + Send + Sync>;

/// Sends messages to a phone. `false` when it is not connected any more.
pub type Outbox = Box<dyn FnMut(SocketAddr, Vec<ServerMessage>) -> bool + Send>;

/// How often the monitor is read, at most.
const FRAME: Duration = Duration::from_millis(50);

/// How often it is looked at again while there is nothing to show.
const LOOK_AGAIN: Duration = Duration::from_millis(500);

/// A phone that has not asked for this long is not watching any more. It asks every second.
const LEASE: Duration = Duration::from_millis(4_500);

/// A tile that has not changed for this long is sent once more, sharp.
const AT_REST: Duration = Duration::from_millis(350);

/// Up to this many tiles that change at once are sharp straight away: a line being typed, a menu.
const FEW: usize = 6;

/// Packets handed over at a time, between which acknowledgements are looked at.
const BATCH: usize = 32;

/// The phone that watches.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Viewer {
    pub addr: SocketAddr,
    pub key: [u8; 32],
}

/// What a phone asks to see.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Wish {
    pub max_width: u16,
    pub monitor: u8,
    pub view: u8,
}

enum Command {
    Watch(Viewer, Wish),
    Stop(SocketAddr),
    Acknowledged(SocketAddr, u8, u32, Vec<u8>),
}

/// The server's screen, for whoever may see it.
pub struct Screen {
    factory: std::sync::Arc<ScreenFactory>,
    thread: Mutex<Option<mpsc::Sender<Command>>>,
}

impl Screen {
    pub fn new(factory: ScreenFactory) -> Self {
        Self {
            factory: factory.into(),
            thread: Mutex::new(None),
        }
    }

    /// `viewer` wants to see the screen, or still does. `outbox` is used if nobody was watching.
    pub fn watch(&self, viewer: Viewer, wish: Wish, outbox: impl FnOnce() -> Outbox) {
        let mut thread = self.thread.lock().unwrap();
        let command = Command::Watch(viewer, wish);
        let command = match &*thread {
            Some(running) => match running.send(command) {
                Ok(()) => return,
                Err(mpsc::SendError(command)) => command,
            },
            None => command,
        };
        let (tx, rx) = mpsc::channel();
        let _ = tx.send(command);
        let factory = std::sync::Arc::clone(&self.factory);
        let outbox = outbox();
        let started = std::thread::Builder::new()
            .name("remosa-screen".into())
            .spawn(move || Show::new(factory(), outbox).run(&rx));
        match started {
            Ok(_) => *thread = Some(tx),
            Err(error) => warn!("the screen cannot be shown: {error}"),
        }
    }

    pub fn stop(&self, addr: SocketAddr) {
        self.tell(Command::Stop(addr));
    }

    pub fn acknowledged(&self, addr: SocketAddr, stream: u8, highest: u32, received: Vec<u8>) {
        self.tell(Command::Acknowledged(addr, stream, highest, received));
    }

    fn tell(&self, command: Command) {
        if let Some(thread) = &*self.thread.lock().unwrap() {
            let _ = thread.send(command);
        }
    }
}

/// A picture that is being sent.
struct Stream {
    id: u8,
    monitor: Monitor,
    layout: Layout,
    sender: Sender,
    /// What the monitor showed when it was last read.
    shown: Vec<u8>,
    tiles: Vec<TileState>,
    /// When the frame that is being sent was read, if it is one to learn the network's speed from.
    timing: Option<Instant>,
}

#[derive(Clone, Copy)]
struct TileState {
    changed: Instant,
    sharp: bool,
    sent: bool,
}

struct Show {
    source: Box<dyn ScreenSource>,
    outbox: Outbox,
    watching: Option<(Viewer, Wish)>,
    lease: Instant,
    state: ScreenState,
    monitors: u8,
    stream: Option<Stream>,
    cursor: Option<ScreenCursor>,
    next_frame: Instant,
    /// The quality of what moves, which follows how fast it gets across.
    draft: u8,
    /// Where the next read goes, kept so that memory is not asked for again every time.
    spare: Vec<u8>,
    gone: bool,
}

fn next_stream_id() -> u8 {
    static NEXT: AtomicU8 = AtomicU8::new(1);
    NEXT.fetch_add(1, Ordering::Relaxed)
}

impl Show {
    fn new(source: Box<dyn ScreenSource>, outbox: Outbox) -> Self {
        let now = Instant::now();
        Self {
            source,
            outbox,
            watching: None,
            lease: now + LEASE,
            state: ScreenState::Showing,
            monitors: 0,
            stream: None,
            cursor: None,
            next_frame: now,
            draft: 55,
            spare: Vec::new(),
            gone: false,
        }
    }

    fn run(mut self, commands: &mpsc::Receiver<Command>) {
        let mut wait = Duration::ZERO;
        loop {
            match commands.recv_timeout(wait) {
                Ok(command) => self.handle(command),
                Err(mpsc::RecvTimeoutError::Timeout) => {}
                Err(mpsc::RecvTimeoutError::Disconnected) => return,
            }
            while let Ok(command) = commands.try_recv() {
                self.handle(command);
            }
            let now = Instant::now();
            if self.gone || now >= self.lease {
                if let Some((viewer, _)) = self.watching {
                    info!("the phone at {} stopped watching the screen", viewer.addr);
                }
                return;
            }
            if now >= self.next_frame && !self.is_behind() {
                self.next_frame = now + FRAME;
                self.frame();
            }
            let more = self.send();
            wait = if more {
                Duration::ZERO
            } else {
                self.next_event().saturating_duration_since(Instant::now())
            };
        }
    }

    fn is_behind(&mut self) -> bool {
        self.stream
            .as_mut()
            .is_some_and(|stream| stream.sender.is_behind())
    }

    fn next_event(&mut self) -> Instant {
        let mut next = self.lease;
        if !self.is_behind() {
            next = next.min(self.next_frame);
        }
        if let Some(check) = self.stream.as_ref().and_then(|s| s.sender.next_check()) {
            next = next.min(check);
        }
        next
    }

    fn handle(&mut self, command: Command) {
        match command {
            Command::Watch(viewer, wish) => self.watch(viewer, wish),
            Command::Stop(addr) => {
                if self.is_watching(addr) {
                    self.gone = true;
                }
            }
            Command::Acknowledged(addr, id, highest, received) => {
                if self.is_watching(addr) {
                    if let Some(stream) = self.stream.as_mut().filter(|stream| stream.id == id) {
                        stream
                            .sender
                            .acknowledged(highest, &received, Instant::now());
                    }
                }
            }
        }
    }

    fn is_watching(&self, addr: SocketAddr) -> bool {
        self.watching.is_some_and(|(viewer, _)| viewer.addr == addr)
    }

    fn watch(&mut self, viewer: Viewer, wish: Wish) {
        match self.watching {
            // The same phone may be back from another address.
            Some((now, _)) if now.key != viewer.key => {
                let busy = ScreenInfo {
                    stream: 0,
                    state: ScreenState::Busy,
                    width: 0,
                    height: 0,
                    tile: 0,
                    monitor: 0,
                    monitors: 0,
                };
                (self.outbox)(viewer.addr, vec![ServerMessage::ScreenInfo(busy)]);
                return;
            }
            Some(now) if now == (viewer, wish) => {}
            before => {
                if before.is_none() {
                    info!("the phone at {} is watching the screen", viewer.addr);
                }
                self.watching = Some((viewer, wish));
                self.stream = None;
                self.next_frame = Instant::now();
                self.lease = Instant::now() + LEASE;
                return;
            }
        }
        self.lease = Instant::now() + LEASE;
        // Either may have been lost.
        self.tell_info();
        if let Some(cursor) = self.cursor {
            self.tell(vec![ServerMessage::ScreenCursor(cursor)]);
        }
    }

    fn tell(&mut self, messages: Vec<ServerMessage>) {
        if let Some((viewer, _)) = self.watching {
            if !(self.outbox)(viewer.addr, messages) {
                self.gone = true;
            }
        }
    }

    fn tell_info(&mut self) {
        let Some((_, wish)) = self.watching else {
            return;
        };
        let (stream, (width, height)) = match &self.stream {
            Some(stream) => (stream.id, stream.layout.size),
            // Nothing has been seen yet.
            None if self.state == ScreenState::Showing => return,
            None => (0, (0, 0)),
        };
        let info = ScreenInfo {
            stream,
            state: self.state,
            width,
            height,
            tile: TILE,
            monitor: wish.monitor.min(self.monitors.saturating_sub(1)),
            monitors: self.monitors,
        };
        self.tell(vec![ServerMessage::ScreenInfo(info)]);
    }

    fn set_state(&mut self, state: ScreenState) {
        if std::mem::replace(&mut self.state, state) != state {
            self.tell_info();
        }
        if state != ScreenState::Showing {
            self.next_frame = Instant::now() + LOOK_AGAIN;
        }
    }

    /// Reads the monitor and prepares what changed.
    fn frame(&mut self) {
        let Some((_, wish)) = self.watching else {
            return;
        };
        let monitors = self.source.monitors();
        self.monitors = monitors.len().min(255) as u8;
        // One that was unplugged gives way to the main one.
        let Some(&monitor) = monitors.get(usize::from(wish.monitor)).or(monitors.first()) else {
            return self.set_state(ScreenState::Unavailable);
        };
        let mut pixels = std::mem::take(&mut self.spare);
        let layout = Layout::new(&monitor, wish.max_width);
        match self.source.read(monitor, &mut pixels) {
            Ok(()) if pixels.len() == layout.source_bytes() => {}
            Err(PlatformError::SecureDesktop) => return self.set_state(ScreenState::Locked),
            _ => return self.set_state(ScreenState::Unavailable),
        }

        let now = Instant::now();
        let fresh = !self
            .stream
            .as_ref()
            .is_some_and(|stream| stream.monitor == monitor && stream.layout == layout);
        if fresh {
            let id = next_stream_id();
            self.cursor = None;
            self.stream = Some(Stream {
                id,
                monitor,
                layout,
                sender: Sender::new(id, layout.tiles()),
                shown: vec![0; pixels.len()],
                tiles: vec![
                    TileState {
                        changed: now,
                        sharp: false,
                        sent: false,
                    };
                    layout.tiles()
                ],
                timing: None,
            });
            self.state = ScreenState::Showing;
            self.tell_info();
        }
        self.set_state(ScreenState::Showing);

        let draft = self.draft;
        let stream = self.stream.as_mut().expect("there is one now");
        let changed: Vec<usize> = (0..layout.tiles())
            .filter(|&tile| {
                !stream.tiles[tile].sent || layout.changed(tile, &stream.shown, &pixels)
            })
            .collect();
        for &tile in &changed {
            stream.tiles[tile].changed = now;
        }
        let quality = if changed.len() <= FEW {
            Quality::Sharp
        } else {
            Quality::Draft(draft)
        };
        let mut work: Vec<(usize, Quality)> = changed.iter().map(|&tile| (tile, quality)).collect();
        if changed.is_empty() && stream.sender.is_done() {
            let rested = (0..layout.tiles()).filter(|&tile| {
                !stream.tiles[tile].sharp && now - stream.tiles[tile].changed >= AT_REST
            });
            work.extend(rested.take(8).map(|tile| (tile, Quality::Sharp)));
        }
        if quality != Quality::Sharp {
            stream.timing = Some(now);
        }
        for (tile, quality, jpeg) in encode(&layout, &pixels, &work) {
            stream.tiles[tile].sharp = quality == Quality::Sharp;
            stream.tiles[tile].sent = true;
            stream.sender.put(tile, jpeg);
        }
        self.spare = std::mem::replace(&mut stream.shown, pixels);
        self.look_for_the_pointer();
    }

    fn look_for_the_pointer(&mut self) {
        let Some(stream) = &self.stream else { return };
        let at = self.source.cursor().and_then(|at| stream.monitor.part(at));
        let (x, y) = at.unwrap_or_default();
        let cursor = ScreenCursor {
            stream: stream.id,
            visible: at.is_some(),
            x,
            y,
        };
        if self.cursor.replace(cursor) != Some(cursor) {
            self.tell(vec![ServerMessage::ScreenCursor(cursor)]);
        }
    }

    /// Sends what the network has room for, but not all of it at once. Says whether there is more.
    fn send(&mut self) -> bool {
        let Some(stream) = &mut self.stream else {
            return false;
        };
        let now = Instant::now();
        stream.sender.check(now);
        let mut batch = Vec::new();
        while batch.len() < BATCH {
            match stream.sender.take(now) {
                Some(packet) => batch.push(ServerMessage::ScreenTile(packet)),
                None => break,
            }
        }
        if !stream.sender.is_behind() {
            if let Some(read) = stream.timing.take() {
                // What moves is worth more when it is prompt than when it is pretty.
                match now - read {
                    long if long > Duration::from_millis(120) => {
                        self.draft = self.draft.saturating_sub(8).max(25);
                    }
                    short if short < Duration::from_millis(60) => {
                        self.draft = (self.draft + 3).min(72);
                    }
                    _ => {}
                }
            }
        }
        let more = batch.len() == BATCH;
        if !batch.is_empty() {
            self.tell(batch);
        }
        more
    }
}

/// Encodes tiles, sharing many of them among a few threads.
fn encode(
    layout: &Layout,
    pixels: &[u8],
    work: &[(usize, Quality)],
) -> Vec<(usize, Quality, Vec<u8>)> {
    let one =
        |&(tile, quality): &(usize, Quality)| (tile, quality, layout.encode(tile, pixels, quality));
    let threads = std::thread::available_parallelism().map_or(1, |n| (n.get() / 2).clamp(1, 4));
    if work.len() <= FEW || threads == 1 {
        return work.iter().map(one).collect();
    }
    std::thread::scope(|scope| {
        let shares: Vec<_> = work
            .chunks(work.len().div_ceil(threads))
            .map(|share| scope.spawn(move || share.iter().map(one).collect::<Vec<_>>()))
            .collect();
        shares
            .into_iter()
            .flat_map(|share| share.join().expect("encoding does not panic"))
            .collect()
    })
}

#[cfg(test)]
mod tests;
