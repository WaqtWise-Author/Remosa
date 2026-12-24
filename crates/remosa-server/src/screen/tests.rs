//! The whole of it against a screen and a phone that are made up.

use super::*;
use remosa_protocol::ScreenTile;
use std::collections::HashMap;
use std::sync::Arc;

const BLACK: [u8; 4] = [0, 0, 0, 0];
const RED: [u8; 4] = [0, 0, 255, 0];
const GREEN: [u8; 4] = [0, 255, 0, 0];

struct Desktop {
    monitors: Vec<Monitor>,
    /// Filled rectangles, each over the ones before: left, top, right, bottom on the monitor, and the colour.
    painted: Vec<([i32; 4], [u8; 4])>,
    locked: bool,
    cursor: Option<(i32, i32)>,
    reads: usize,
}

struct Fake(Arc<Mutex<Desktop>>);

impl ScreenSource for Fake {
    fn monitors(&mut self) -> Vec<Monitor> {
        self.0.lock().unwrap().monitors.clone()
    }

    fn read(&mut self, monitor: Monitor, pixels: &mut Vec<u8>) -> Result<(), PlatformError> {
        let mut desktop = self.0.lock().unwrap();
        desktop.reads += 1;
        if desktop.locked {
            return Err(PlatformError::SecureDesktop);
        }
        pixels.clear();
        for y in 0..monitor.height {
            for x in 0..monitor.width {
                let inside = |r: &[i32; 4]| (r[0]..r[2]).contains(&x) && (r[1]..r[3]).contains(&y);
                let top = desktop.painted.iter().rev().find(|(r, _)| inside(r));
                pixels.extend(top.map_or(BLACK, |(_, colour)| *colour));
            }
        }
        Ok(())
    }

    fn cursor(&mut self) -> Option<(i32, i32)> {
        self.0.lock().unwrap().cursor
    }
}

fn monitor(left: i32, width: i32, height: i32) -> Monitor {
    Monitor {
        left,
        top: 0,
        width,
        height,
    }
}

fn desktop() -> Arc<Mutex<Desktop>> {
    Arc::new(Mutex::new(Desktop {
        monitors: vec![monitor(0, 600, 400), monitor(600, 400, 300)],
        painted: vec![([0, 0, 600, 400], RED)],
        locked: false,
        cursor: Some((300, 100)),
        reads: 0,
    }))
}

fn viewer(port: u16, key: u8) -> Viewer {
    Viewer {
        addr: SocketAddr::from(([10, 0, 0, 1], port)),
        key: [key; 32],
    }
}

const WISH: Wish = Wish {
    max_width: 1920,
    monitor: 0,
    view: 1,
};

type Parts = Vec<Option<Vec<u8>>>;

/// A phone that watches, and what it sees.
struct Phone {
    viewer: Viewer,
    screen: Arc<Screen>,
    inbox: mpsc::Receiver<(SocketAddr, ServerMessage)>,
    outbox: mpsc::Sender<(SocketAddr, ServerMessage)>,
    connected: Arc<Mutex<bool>>,
    info: Option<ScreenInfo>,
    cursor: Option<ScreenCursor>,
    parts: HashMap<u16, (u16, Parts)>,
    tiles: HashMap<u16, Vec<u8>>,
    received: usize,
    /// What it asked for last. While it waits for something it goes on asking, as a phone does.
    wish: std::cell::Cell<Option<Wish>>,
}

impl Phone {
    fn new(desktop: &Arc<Mutex<Desktop>>) -> Self {
        let desktop = Arc::clone(desktop);
        let (outbox, inbox) = mpsc::channel();
        Self {
            viewer: viewer(1, 1),
            screen: Arc::new(Screen::new(Box::new(move || {
                Box::new(Fake(Arc::clone(&desktop)))
            }))),
            inbox,
            outbox,
            connected: Arc::new(Mutex::new(true)),
            info: None,
            cursor: None,
            parts: HashMap::new(),
            tiles: HashMap::new(),
            received: 0,
            wish: std::cell::Cell::new(None),
        }
    }

    fn watch_as(&self, viewer: Viewer, wish: Wish) {
        self.screen.watch(viewer, wish, || {
            let (tx, connected) = (self.outbox.clone(), Arc::clone(&self.connected));
            Box::new(move |to, messages| {
                for message in messages {
                    let _ = tx.send((to, message));
                }
                *connected.lock().unwrap()
            })
        });
    }

    fn watch(&self, wish: Wish) {
        self.wish.set(Some(wish));
        self.watch_as(self.viewer, wish);
    }

    fn tile(&mut self, packet: ScreenTile) {
        self.received += 1;
        let entry = self.parts.entry(packet.tile).or_default();
        if entry.0 != packet.version {
            *entry = (packet.version, vec![None; packet.parts.into()]);
        }
        entry.1[usize::from(packet.part)] = Some(packet.data);
        if entry.1.iter().all(Option::is_some) {
            let whole = entry.1.iter().flatten().flatten().copied().collect();
            self.tiles.insert(packet.tile, whole);
        }
        self.screen
            .acknowledged(self.viewer.addr, packet.stream, packet.seq, vec![1]);
    }

    /// Takes in what comes until `done`, or fails.
    #[track_caller]
    fn until(&mut self, what: &str, done: impl Fn(&Self) -> bool) {
        let deadline = Instant::now() + Duration::from_secs(20);
        let mut asked = Instant::now();
        while !done(self) {
            assert!(Instant::now() < deadline, "never: {what}");
            if asked.elapsed() > Duration::from_secs(1) {
                asked = Instant::now();
                if let Some(wish) = self.wish.get() {
                    self.watch(wish);
                }
            }
            self.take();
        }
    }

    /// Takes in the next message, if one comes soon.
    fn take(&mut self) {
        let Ok((_, message)) = self.inbox.recv_timeout(Duration::from_millis(20)) else {
            return;
        };
        match message {
            ServerMessage::ScreenInfo(info) => {
                if self.info.map(|before| before.stream) != Some(info.stream) {
                    self.parts.clear();
                    self.tiles.clear();
                }
                self.info = Some(info);
            }
            ServerMessage::ScreenTile(tile) => {
                if self.info.is_some_and(|info| info.stream == tile.stream) {
                    self.tile(tile);
                }
            }
            ServerMessage::ScreenCursor(cursor) => self.cursor = Some(cursor),
            other => panic!("{other:?}"),
        }
    }

    /// The colour of a pixel of the picture, as blue, green, red.
    fn pixel(&self, x: u16, y: u16) -> Option<[u8; 3]> {
        let columns = self.info?.width.div_ceil(TILE);
        let jpeg = self.tiles.get(&(y / TILE * columns + x / TILE))?;
        let mut decoder = jpeg_decoder::Decoder::new(&jpeg[..]);
        let pixels = decoder.decode().unwrap();
        let width = usize::from(decoder.info().unwrap().width);
        let at = (usize::from(y % TILE) * width + usize::from(x % TILE)) * 3;
        Some([pixels[at + 2], pixels[at + 1], pixels[at]])
    }

    fn shows(&self, x: u16, y: u16, colour: [u8; 4]) -> bool {
        self.pixel(x, y)
            .is_some_and(|pixel| pixel.iter().zip(colour).all(|(&a, b)| a.abs_diff(b) < 24))
    }
}

#[test]
fn a_phone_sees_the_screen_and_then_what_changes_on_it() {
    let desktop = desktop();
    let mut phone = Phone::new(&desktop);
    phone.watch(WISH);
    phone.until("the whole picture", |phone| phone.tiles.len() == 12);
    let info = phone.info.unwrap();
    assert_eq!((info.width, info.height, info.tile), (600, 400, TILE));
    assert_eq!((info.monitor, info.monitors), (0, 2));
    assert_eq!(info.state, ScreenState::Showing);
    for (x, y) in [(0, 0), (599, 399), (300, 200)] {
        assert!(phone.shows(x, y, RED), "{x},{y}");
    }
    let cursor = phone.cursor.unwrap();
    assert!(cursor.visible);
    assert_eq!(monitor(0, 600, 400).pixel(cursor.x, cursor.y), (300, 100));

    let before = phone.received;
    {
        let mut desktop = desktop.lock().unwrap();
        desktop.painted.push(([200, 200, 260, 260], GREEN));
        desktop.cursor = Some((700, 10));
    }
    phone.until("the change", |phone| phone.shows(230, 230, GREEN));
    assert!(phone.shows(100, 100, RED));
    phone.until("the pointer leaving", |phone| {
        phone.cursor.is_some_and(|cursor| !cursor.visible)
    });
    assert!(phone.received > before);
}

#[test]
fn a_screen_at_rest_becomes_sharp_and_then_nothing_is_sent() {
    let desktop = desktop();
    let mut phone = Phone::new(&desktop);
    phone.watch(WISH);
    phone.until("the whole picture", |phone| phone.tiles.len() == 12);
    phone.until("sharp tiles", |phone| {
        phone.tiles.values().all(|t| sharp(t))
    });
    // One that was sent twice may still come, but then it is quiet, although the phone is still there.
    let deadline = Instant::now() + Duration::from_secs(20);
    let (mut asked, mut quiet) = (Instant::now(), Instant::now());
    while quiet.elapsed() < Duration::from_millis(400) {
        if asked.elapsed() > Duration::from_secs(1) {
            asked = Instant::now();
            phone.watch(WISH);
        }
        let before = phone.received;
        phone.take();
        if phone.received > before {
            quiet = Instant::now();
        }
        assert!(Instant::now() < deadline, "it never stops sending");
    }
}

/// Whether a JPEG has its colours at full resolution.
fn sharp(jpeg: &[u8]) -> bool {
    let frame = jpeg.windows(2).position(|two| two == [0xFF, 0xC0]).unwrap();
    // Marker, length, depth, height, width, the number of components, and the first one's name.
    jpeg[frame + 11] == 0x11
}

#[test]
fn another_monitor_and_another_size_start_a_new_picture() {
    let desktop = desktop();
    let mut phone = Phone::new(&desktop);
    phone.watch(WISH);
    phone.until("the first monitor", |phone| phone.tiles.len() == 12);
    let first = phone.info.unwrap().stream;

    phone.watch(Wish { monitor: 1, ..WISH });
    phone.until("the second", |phone| {
        phone.info.unwrap().stream != first && phone.tiles.len() == 6
    });
    let info = phone.info.unwrap();
    assert_eq!((info.width, info.height, info.monitor), (400, 300, 1));

    // It is unplugged.
    desktop.lock().unwrap().monitors.pop();
    phone.until("the main one again", |phone| {
        let info = phone.info.unwrap();
        info.width == 600 && info.monitor == 0 && phone.tiles.len() == 12
    });

    phone.watch(Wish {
        max_width: 330,
        ..WISH
    });
    phone.until("a small one", |phone| {
        phone.info.unwrap().width == 330 && phone.tiles.len() == 4
    });
    let small = phone.info.unwrap();
    assert_eq!(small.height, 220);

    // The app was started again and has nothing.
    phone.watch(Wish {
        max_width: 330,
        view: 2,
        ..WISH
    });
    phone.until("all of it once more", |phone| {
        phone.info.unwrap().stream != small.stream && phone.tiles.len() == 4
    });
}

#[test]
fn a_locked_computer_shows_nothing_and_says_why() {
    let desktop = desktop();
    desktop.lock().unwrap().locked = true;
    let mut phone = Phone::new(&desktop);
    phone.watch(WISH);
    phone.until("why", |phone| {
        phone.info.is_some_and(|i| i.state == ScreenState::Locked)
    });
    assert!(phone.tiles.is_empty());
    desktop.lock().unwrap().locked = false;
    phone.until("the picture", |phone| {
        phone.info.unwrap().state == ScreenState::Showing && phone.tiles.len() == 12
    });
    desktop.lock().unwrap().locked = true;
    phone.until("why, again", |phone| {
        phone.info.unwrap().state == ScreenState::Locked
    });
}

#[test]
fn only_one_phone_watches_at_a_time_from_wherever_it_is() {
    let desktop = desktop();
    let mut phone = Phone::new(&desktop);
    phone.watch(WISH);
    phone.until("the whole picture", |phone| phone.tiles.len() == 12);

    let other = viewer(2, 2);
    phone.watch_as(other, WISH);
    let deadline = Instant::now() + Duration::from_secs(5);
    let told = loop {
        assert!(Instant::now() < deadline);
        match phone.inbox.recv_timeout(Duration::from_secs(5)).unwrap() {
            (to, ServerMessage::ScreenInfo(info)) if to == other.addr => break info,
            (to, _) => assert_eq!(to, phone.viewer.addr),
        }
    };
    assert_eq!(told.state, ScreenState::Busy);

    // The same phone, after it changed networks.
    phone.viewer = viewer(3, 1);
    phone.info = None;
    phone.tiles.clear();
    phone.watch(WISH);
    phone.until("the picture at the new address", |phone| {
        phone.tiles.len() == 12
    });
}

#[test]
fn the_screen_is_not_read_when_nobody_watches() {
    let desktop = desktop();
    let mut phone = Phone::new(&desktop);
    let reads = || desktop.lock().unwrap().reads;
    // The phone goes on saying what arrived: the screen is also left alone while it is behind.
    let is_read = |phone: &mut Phone| {
        let before = reads();
        phone.until("the screen being read", |_| reads() > before + 1);
    };
    let is_left_alone = || {
        // What had begun may end.
        std::thread::sleep(Duration::from_millis(300));
        let before = reads();
        std::thread::sleep(Duration::from_millis(300));
        assert_eq!(reads(), before);
    };
    is_left_alone();

    phone.watch(WISH);
    phone.until("the whole picture", |phone| phone.tiles.len() == 12);
    is_read(&mut phone);
    // Somebody else cannot stop it.
    phone.screen.stop(viewer(9, 9).addr);
    is_read(&mut phone);
    phone.screen.stop(phone.viewer.addr);
    is_left_alone();

    // Watching again works, and so does the phone vanishing without a word.
    phone.tiles.clear();
    phone.info = None;
    phone.watch(Wish { view: 5, ..WISH });
    phone.until("the picture again", |phone| phone.tiles.len() == 12);
    is_read(&mut phone);
    std::thread::sleep(LEASE);
    // The lease ran out.
    is_left_alone();

    phone.watch(Wish { view: 6, ..WISH });
    phone.until("the picture once more", |phone| {
        phone
            .info
            .is_some_and(|info| info.state == ScreenState::Showing)
    });
    *phone.connected.lock().unwrap() = false;
    desktop
        .lock()
        .unwrap()
        .painted
        .push(([0, 0, 600, 400], GREEN));
    // The session is gone, which is noticed when there is something to send.
    is_left_alone();
}
