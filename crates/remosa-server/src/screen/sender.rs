//! Gets the latest picture across a network that loses packets, as fast as it will go.
//!
//! What matters is that the phone ends up with the newest version of every tile, not that it sees each one. So every
//! packet is numbered and acknowledged, a lost one is sent again only while what it carries is still the newest, and
//! how much may be under way at a time follows what the network turns out to take. There are no sockets and no clock
//! in here, so all of it can be tested against a network that is made up.

use remosa_protocol::{ScreenTile, MAX_ACK_BYTES};
use std::collections::{BTreeMap, VecDeque};
use std::time::{Duration, Instant};

/// The part of a tile in one packet. With what is wrapped around it, it stays below what a network carries whole.
pub const PART_BYTES: usize = 1_100;

/// How much may be under way: at first, at least and at most. The most is what the phone's acknowledgements can
/// still tell apart (the latest 256 packets), and no more than a phone's receive buffer holds.
const WINDOW_START: usize = 48 * PART_BYTES;
const WINDOW_LEAST: usize = 8 * PART_BYTES;
const WINDOW_MOST: usize = 200 * PART_BYTES;

/// A packet this far behind the newest to arrive is lost and not merely late.
const LATE: u32 = 20;

const TIMEOUT_LEAST: Duration = Duration::from_millis(60);
const TIMEOUT_MOST: Duration = Duration::from_millis(800);

#[derive(Debug, Clone, Copy)]
struct Part {
    tile: usize,
    version: u16,
    part: u8,
}

struct Sent {
    part: Part,
    at: Instant,
    bytes: usize,
}

#[derive(Default)]
struct Tile {
    version: u16,
    jpeg: Vec<u8>,
}

impl Tile {
    fn parts(&self) -> usize {
        self.jpeg.len().div_ceil(PART_BYTES)
    }
}

pub struct Sender {
    stream: u8,
    tiles: Vec<Tile>,
    next: u32,
    waiting: VecDeque<Part>,
    under_way: BTreeMap<u32, Sent>,
    bytes_under_way: usize,
    window: usize,
    /// Above this the window grows carefully.
    careful_above: usize,
    /// Losses among packets before this one have been answered with a smaller window already.
    forgiven_before: u32,
    trip: Option<Duration>,
    wobble: Duration,
    /// How many timeouts there were in a row.
    timeouts: u32,
}

impl Sender {
    pub fn new(stream: u8, tiles: usize) -> Self {
        Self {
            stream,
            tiles: (0..tiles).map(|_| Tile::default()).collect(),
            next: 0,
            waiting: VecDeque::new(),
            under_way: BTreeMap::new(),
            bytes_under_way: 0,
            window: WINDOW_START,
            careful_above: usize::MAX,
            forgiven_before: 0,
            trip: None,
            wobble: Duration::ZERO,
            timeouts: 0,
        }
    }

    /// Gives a tile a new content. Whatever it had before is not sent any more.
    pub fn put(&mut self, tile: usize, jpeg: Vec<u8>) {
        let this = &mut self.tiles[tile];
        this.version = this.version.wrapping_add(1);
        this.jpeg = jpeg;
        let version = this.version;
        debug_assert!(this.parts() <= usize::from(u8::MAX));
        self.waiting.extend(
            (0..this.parts().min(u8::MAX.into()) as u8).map(|part| Part {
                tile,
                version,
                part,
            }),
        );
    }

    fn is_current(&self, part: &Part) -> bool {
        self.tiles[part.tile].version == part.version
    }

    /// Whether something still waits to be sent.
    pub fn is_behind(&mut self) -> bool {
        while let Some(part) = self.waiting.front() {
            if self.is_current(part) {
                return true;
            }
            self.waiting.pop_front();
        }
        false
    }

    /// Whether the phone has everything.
    pub fn is_done(&mut self) -> bool {
        !self.is_behind() && self.under_way.is_empty()
    }

    /// The next packet to send, if the network has room for it.
    pub fn take(&mut self, now: Instant) -> Option<ScreenTile> {
        if !self.is_behind() || self.bytes_under_way >= self.window {
            return None;
        }
        let part = self.waiting.pop_front()?;
        let tile = &self.tiles[part.tile];
        let start = usize::from(part.part) * PART_BYTES;
        let data = tile.jpeg[start..tile.jpeg.len().min(start + PART_BYTES)].to_vec();
        let seq = self.next;
        self.next = self.next.wrapping_add(1);
        self.bytes_under_way += data.len();
        self.under_way.insert(
            seq,
            Sent {
                part,
                at: now,
                bytes: data.len(),
            },
        );
        Some(ScreenTile {
            stream: self.stream,
            seq,
            tile: part.tile as u16,
            version: part.version,
            part: part.part,
            parts: tile.parts() as u8,
            data,
        })
    }

    /// Takes in what the phone says has arrived.
    pub fn acknowledged(&mut self, highest: u32, received: &[u8], now: Instant) {
        // Nothing that was not sent can have arrived.
        if highest >= self.next {
            return;
        }
        let limited = self.bytes_under_way * 2 >= self.window;
        let mut arrived = 0;
        let mut latest = None;
        let bits = received.iter().take(MAX_ACK_BYTES).enumerate();
        for (i, bit) in bits.flat_map(|(byte, bits)| {
            (0..8)
                .filter(move |bit| bits & (1 << bit) != 0)
                .map(move |bit| (byte as u32, bit))
        }) {
            let Some(seq) = highest.checked_sub(i * 8 + bit) else {
                continue;
            };
            if let Some(sent) = self.under_way.remove(&seq) {
                self.bytes_under_way -= sent.bytes;
                arrived += sent.bytes;
                latest = latest.max(Some(sent.at));
            }
        }
        if let Some(sent) = latest {
            self.timed(now.saturating_duration_since(sent));
            self.timeouts = 0;
        }
        if limited {
            let more = if self.window < self.careful_above {
                arrived
            } else {
                PART_BYTES * arrived / self.window
            };
            self.window = (self.window + more).min(WINDOW_MOST);
        }

        let lost: Vec<u32> = self
            .under_way
            .range(..highest.saturating_sub(LATE - 1))
            .map(|(&seq, _)| seq)
            .collect();
        self.lost(&lost, 7);
    }

    /// Learns from how long a packet and its acknowledgement took.
    fn timed(&mut self, took: Duration) {
        match self.trip {
            None => {
                self.trip = Some(took);
                self.wobble = took / 2;
            }
            Some(trip) => {
                self.wobble = (self.wobble * 3 + trip.abs_diff(took)) / 4;
                self.trip = Some((trip * 7 + took) / 8);
            }
        }
    }

    /// Sends the packets `seqs` again and leaves the window at `tenths` of what it was, once for each time the
    /// network was too full.
    fn lost(&mut self, seqs: &[u32], tenths: usize) {
        let Some(last) = seqs.last() else { return };
        for seq in seqs.iter().rev() {
            if let Some(sent) = self.under_way.remove(seq) {
                self.bytes_under_way -= sent.bytes;
                if self.is_current(&sent.part) {
                    self.waiting.push_front(sent.part);
                }
            }
        }
        if *last >= self.forgiven_before {
            self.window = (self.window * tenths / 10).max(WINDOW_LEAST);
            self.careful_above = self.window;
            self.forgiven_before = self.next;
        }
    }

    fn timeout(&self) -> Duration {
        let usual = self.trip.unwrap_or(Duration::from_millis(100)) * 2 + self.wobble * 4;
        (usual.max(TIMEOUT_LEAST) * 2u32.pow(self.timeouts.min(4))).min(TIMEOUT_MOST)
    }

    /// When [`check`](Self::check) has something to do.
    pub fn next_check(&self) -> Option<Instant> {
        let oldest = self.under_way.values().map(|sent| sent.at).min()?;
        Some(oldest + self.timeout())
    }

    /// Gives up on packets that have been silent for too long. This is what notices when the last ones were lost, or
    /// every one.
    pub fn check(&mut self, now: Instant) {
        let timeout = self.timeout();
        let lost: Vec<u32> = self
            .under_way
            .iter()
            .filter(|(_, sent)| now.saturating_duration_since(sent.at) >= timeout)
            .map(|(&seq, _)| seq)
            .collect();
        if !lost.is_empty() {
            self.lost(&lost, 5);
            self.timeouts += 1;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use rand::{rngs::StdRng, Rng, SeedableRng};

    type Parts = Vec<Option<Vec<u8>>>;

    /// The phone's half: puts tiles together, and says what arrived.
    #[derive(Default)]
    struct Phone {
        parts: BTreeMap<u16, (u16, Parts)>,
        tiles: BTreeMap<u16, Vec<u8>>,
        arrived: Vec<u32>,
    }

    impl Phone {
        fn receive(&mut self, packet: ScreenTile) {
            self.arrived.push(packet.seq);
            let entry = self.parts.entry(packet.tile).or_default();
            if entry.0 != packet.version {
                *entry = (packet.version, vec![None; packet.parts.into()]);
            }
            entry.1[usize::from(packet.part)] = Some(packet.data);
            if entry.1.iter().all(Option::is_some) {
                let whole = entry.1.iter().flatten().flatten().copied().collect();
                self.tiles.insert(packet.tile, whole);
            }
        }

        fn acknowledgement(&self) -> (u32, Vec<u8>) {
            let highest = *self.arrived.iter().max().unwrap();
            let mut bits = vec![0u8; MAX_ACK_BYTES];
            for seq in &self.arrived {
                let behind = (highest - seq) as usize;
                if behind < MAX_ACK_BYTES * 8 {
                    bits[behind / 8] |= 1 << (behind % 8);
                }
            }
            (highest, bits)
        }
    }

    const MS: Duration = Duration::from_millis(1);

    /// A network with room for `speed` packets a millisecond, a queue, and bad luck.
    struct Network {
        delay: Duration,
        speed: usize,
        queue: usize,
        loss: f64,
        luck: StdRng,
    }

    impl Network {
        fn new(speed: usize, loss: f64) -> Self {
            Self {
                delay: 4 * MS,
                speed,
                queue: 200,
                loss,
                luck: StdRng::seed_from_u64(1),
            }
        }

        /// Runs until the phone has everything, and says how long that took and how many packets.
        fn run(&mut self, sender: &mut Sender, phone: &mut Phone, now: &mut Instant) -> (u32, u32) {
            let mut queue: VecDeque<ScreenTile> = VecDeque::new();
            let mut there: VecDeque<(Instant, ScreenTile)> = VecDeque::new();
            let mut back: VecDeque<(Instant, (u32, Vec<u8>))> = VecDeque::new();
            let mut sent = 0;
            for took in 0..20_000 {
                if sender.is_done() {
                    return (took, sent);
                }
                sender.check(*now);
                while let Some(packet) = sender.take(*now) {
                    sent += 1;
                    if queue.len() < self.queue {
                        queue.push_back(packet);
                    }
                }
                for packet in queue.drain(..self.speed.min(queue.len())) {
                    if !self.luck.gen_bool(self.loss) {
                        there.push_back((*now + self.delay, packet));
                    }
                }
                let mut any = false;
                while there.front().is_some_and(|(at, _)| at <= now) {
                    phone.receive(there.pop_front().unwrap().1);
                    any = true;
                }
                if any && !self.luck.gen_bool(self.loss) {
                    back.push_back((*now + self.delay, phone.acknowledgement()));
                }
                while back.front().is_some_and(|(at, _)| at <= now) {
                    let (highest, bits) = back.pop_front().unwrap().1;
                    sender.acknowledged(highest, &bits, *now);
                }
                *now += MS;
            }
            panic!("it never arrived");
        }
    }

    fn content(tile: usize, bytes: usize) -> Vec<u8> {
        (0..bytes).map(|i| (i * 7 + tile * 31) as u8).collect()
    }

    fn picture(sender: &mut Sender, tiles: usize, bytes: usize) {
        for tile in 0..tiles {
            sender.put(tile, content(tile, bytes + tile));
        }
    }

    #[test]
    fn a_picture_arrives_whole_whatever_the_network_loses() {
        for loss in [0.0, 0.02, 0.2, 0.5] {
            let mut sender = Sender::new(1, 60);
            let mut phone = Phone::default();
            picture(&mut sender, 60, 4_000);
            Network::new(20, loss).run(&mut sender, &mut phone, &mut Instant::now());
            assert_eq!(phone.tiles.len(), 60);
            for (tile, jpeg) in &phone.tiles {
                let tile = usize::from(*tile);
                assert_eq!(*jpeg, content(tile, 4_000 + tile), "loss {loss}");
            }
        }
    }

    #[test]
    fn a_good_network_is_used_well_and_nothing_is_sent_twice() {
        let mut sender = Sender::new(1, 60);
        let mut phone = Phone::default();
        picture(&mut sender, 60, 4_300);
        // 240 packets, at 10 a millisecond (90 megabits a second) and 8 ms for the trip.
        let (took, sent) = Network::new(10, 0.0).run(&mut sender, &mut phone, &mut Instant::now());
        assert_eq!(sent, 240);
        assert!(took <= 50, "{took} ms");
    }

    #[test]
    fn a_slow_network_is_not_drowned() {
        let mut sender = Sender::new(1, 60);
        let mut phone = Phone::default();
        let mut network = Network::new(1, 0.0);
        network.queue = 30;
        let mut now = Instant::now();
        let mut total = (0, 0);
        for _ in 0..5 {
            picture(&mut sender, 60, 4_300);
            let (took, sent) = network.run(&mut sender, &mut phone, &mut now);
            total = (total.0 + took, total.1 + sent);
        }
        // 1200 packets at one a millisecond.
        assert!(total.1 < 1_500, "{} packets sent", total.1);
        assert!(total.0 < 2_000, "{} ms", total.0);
    }

    #[test]
    fn only_the_newest_version_of_a_tile_is_sent() {
        let now = Instant::now();
        let mut sender = Sender::new(1, 2);
        sender.put(0, content(0, 5 * PART_BYTES));
        assert_eq!(sender.take(now).unwrap().version, 1);
        sender.put(0, content(9, 10));
        let packet = sender.take(now).unwrap();
        assert_eq!((packet.version, packet.parts), (2, 1));
        assert!(!sender.is_behind());
        // The first was lost, and is of no use any more.
        sender.check(now + Duration::from_secs(1));
        assert_eq!(sender.take(now).unwrap().version, 2);
        assert!(sender.take(now).is_none());
    }

    #[test]
    fn a_phone_that_says_nothing_is_asked_less_and_less_often() {
        let mut sender = Sender::new(1, 1);
        let mut now = Instant::now();
        sender.put(0, content(0, 10));
        let mut waits = Vec::new();
        for _ in 0..6 {
            assert!(sender.take(now).is_some());
            let next = sender.next_check().unwrap();
            waits.push(next - now);
            sender.check(next - MS);
            assert!(sender.take(next).is_none(), "not yet");
            now = next;
            sender.check(now);
        }
        assert!(waits.is_sorted());
        assert_eq!(*waits.last().unwrap(), TIMEOUT_MOST);
    }

    #[test]
    fn an_acknowledgement_of_what_was_never_sent_is_ignored() {
        let now = Instant::now();
        let mut sender = Sender::new(1, 1);
        sender.acknowledged(0, &[0xFF], now);
        sender.put(0, content(0, 10));
        sender.take(now).unwrap();
        sender.acknowledged(5, &[0xFF], now);
        sender.acknowledged(u32::MAX, &[0xFF; 32], now);
        assert!(!sender.is_done());
        sender.acknowledged(0, &[0xFF; 32], now);
        assert!(sender.is_done());
    }
}
