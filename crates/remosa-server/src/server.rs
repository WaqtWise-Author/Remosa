//! The UDP server: discovery, pairing, encrypted sessions and input dispatch.

use crate::clipboard::{truncate_to_char_boundary, ClipboardFactory, ClipboardHandle};
use crate::discovery;
use crate::input::InputWorker;
use crate::invite::{self, Invite};
use crate::pairing::{Admission, Pairing, PairingMode};
use crate::screen::{Outbox, Screen, ScreenFactory, Viewer, Wish};
use crate::sessions::{Session, SessionTable};
use bytes::BytesMut;
use remosa_crypto::{
    compute_fingerprint, CryptoError, HandshakeOutcome, IdentityStore, NoiseResponder, PairingStore,
};
use remosa_platform::ending;
use remosa_platform::files::Files;
use remosa_platform::power::{self, Power};
use remosa_platform::InputBackend;
use remosa_protocol::*;
use std::future::Future;
use std::io;
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, OnceLock};
use std::time::Duration;
use tokio::net::UdpSocket;
use tokio::sync::Mutex;
use tokio::time::Instant;
use tracing::{debug, error, info, warn};

/// Socket receive buffer requested from the OS. A Wi-Fi stall releases a whole
/// backlog of packets at once; the stock 64 KiB buffer overflows and
/// silently drops them. Windows may grant less than asked.
const RECEIVE_BUFFER_BYTES: usize = 1 << 20;

/// A transport datagram is at least: tag (1) + nonce (8) + AEAD tag (16).
const MIN_TRANSPORT_PACKET: usize = 1 + 8 + 16;

/// How long the list of network cards is kept before it is read again. Phones ask for it every couple of seconds.
const WAKE_ADDRESSES_KEPT: Duration = Duration::from_secs(30);

/// How often, and how far apart, phones are told that the computer goes to sleep: a lost packet would leave one
/// trying to reach it. Windows gives two seconds at most.
const GOODBYES: u32 = 3;
const GOODBYE_EVERY: Duration = Duration::from_millis(40);
const GOODBYE_LIMIT: Duration = Duration::from_secs(1);

/// The maintenance rounds after which a computer that said it goes to sleep, and is still running, has not.
const STILL_AWAKE_AFTER: u32 = 10;

/// Largest clipboard text sent to a phone. Replies travel in one UDP datagram;
/// anything much past a path MTU is fragmented and routinely dropped on Wi-Fi,
/// and the phone's receive buffer is only 2 KiB, so a long clipboard used to
/// vanish without trace. A clipped answer beats none.
pub const MAX_CLIPBOARD_REPLY_BYTES: usize = 1200;

#[derive(Debug, Clone)]
pub struct ServerConfig {
    pub bind: SocketAddr,
    /// Directory holding `identity.key` and `trusted_clients.json`.
    pub config_dir: PathBuf,
    pub hostname: String,
    pub pairing: PairingMode,
    /// Join the discovery multicast group and announce on the LAN.
    pub discovery: bool,
    pub announce_interval: Duration,
    /// A session silent for this long is forgotten.
    pub session_idle_timeout: Duration,
    /// Keys and buttons a session holds are released after this much silence.
    pub held_input_timeout: Duration,
    pub maintenance_interval: Duration,
    pub max_sessions: usize,
}

impl ServerConfig {
    pub fn new(config_dir: PathBuf) -> Self {
        Self {
            bind: SocketAddr::from(([0, 0, 0, 0], REMOSA_PORT)),
            config_dir,
            hostname: "Desktop-PC".to_owned(),
            pairing: PairingMode::WhenUnpaired(crate::pairing::DEFAULT_PAIRING_WINDOW),
            discovery: true,
            announce_interval: Duration::from_secs(3),
            session_idle_timeout: Duration::from_secs(60),
            held_input_timeout: Duration::from_secs(10),
            maintenance_interval: Duration::from_secs(1),
            max_sessions: 16,
        }
    }
}

#[derive(Debug, thiserror::Error)]
pub enum ServerError {
    #[error("{0}")]
    Bind(String),
    #[error("identity or pairing storage problem: {0}")]
    Crypto(#[from] CryptoError),
    #[error("could not start a worker thread: {0}")]
    Thread(#[from] io::Error),
}

fn bind_error(addr: SocketAddr, err: &io::Error) -> ServerError {
    let hint = match err.kind() {
        io::ErrorKind::AddrInUse => " (is another Remosa server already running?)",
        io::ErrorKind::PermissionDenied => " (ports below 1024 need elevated rights)",
        _ => "",
    };
    ServerError::Bind(format!("cannot listen on UDP {addr}: {err}{hint}"))
}

struct Identity {
    private: [u8; 32],
    public: [u8; 32],
    fingerprint: String,
}

struct State {
    pairing: Pairing,
    sessions: SessionTable,
}

struct Shared {
    socket: Arc<UdpSocket>,
    identity: Identity,
    state: Mutex<State>,
    input: InputWorker,
    clipboard: ClipboardHandle,
    backend_name: &'static str,
    config: ServerConfig,
    /// The network cards that can wake this computer, and when they were read.
    wake: std::sync::Mutex<Option<(Instant, Vec<MacAddress>)>>,
    /// The screen, if phones may see it.
    screen: OnceLock<Screen>,
    /// The files, if phones may see them.
    files: OnceLock<Arc<dyn Files>>,
    /// The computer is falling asleep, or asleep: nothing is announced or answered, so that no phone calls back.
    asleep: Arc<AtomicBool>,
}

impl Shared {
    fn wake_addresses(&self) -> Vec<MacAddress> {
        let mut kept = self.wake.lock().unwrap();
        match &*kept {
            Some((read, addresses)) if read.elapsed() < WAKE_ADDRESSES_KEPT => addresses.clone(),
            _ => {
                let addresses = remosa_platform::netif::wake_addresses();
                *kept = Some((Instant::now(), addresses.clone()));
                addresses
            }
        }
    }
}

pub struct Server {
    shared: Arc<Shared>,
}

/// A point-in-time summary for the console.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Status {
    pub sessions: usize,
    pub paired_devices: usize,
    pub pairing_window: Option<Duration>,
    /// Time left on the pairing invitation (the QR code), if one has been made.
    pub invitation: Option<Duration>,
    pub accepts_any_device: bool,
}

/// A cloneable handle for controlling a running server (used by the console).
#[derive(Clone)]
pub struct ServerHandle {
    shared: Arc<Shared>,
}

impl ServerHandle {
    /// Tells every phone that the computer goes to sleep, and lets go of them. From here until [`woke`](Self::woke)
    /// this computer is not to be found.
    pub async fn going_to_sleep(&self) {
        let shared = &self.shared;
        shared.asleep.store(true, Ordering::SeqCst);
        let phones = shared.state.lock().await.sessions.addresses();
        for round in 0..GOODBYES {
            if round > 0 && !phones.is_empty() {
                tokio::time::sleep(GOODBYE_EVERY).await;
            }
            for phone in &phones {
                send_reply(shared, *phone, &ServerMessage::GoingToSleep).await;
            }
        }
        let releases = shared.state.lock().await.sessions.clear();
        shared.input.send_all(releases);
    }

    /// The computer is awake again, and phones may find it.
    pub fn woke(&self) {
        self.shared.asleep.store(false, Ordering::SeqCst);
    }

    pub async fn open_pairing(&self, duration: Duration) {
        self.shared
            .state
            .lock()
            .await
            .pairing
            .open_window(Instant::now(), duration);
    }

    pub async fn close_pairing(&self) {
        self.shared.state.lock().await.pairing.close_window();
    }

    pub async fn status(&self) -> Status {
        let state = self.shared.state.lock().await;
        Status {
            sessions: state.sessions.len(),
            paired_devices: state.pairing.paired_count(),
            pairing_window: state.pairing.window_remaining(Instant::now()),
            invitation: state.pairing.invitation_remaining(Instant::now()),
            accepts_any_device: state.pairing.accepts_any_device(),
        }
    }

    /// Makes a pairing invitation for a QR code: a one-time token that lets the phone which scans
    /// it pair even though no pairing window is open. It is good for `ttl`, for one phone, and
    /// replaces any invitation made before it.
    pub async fn create_invite(&self, ttl: Duration) -> Invite {
        let token = self
            .shared
            .state
            .lock()
            .await
            .pairing
            .invite(Instant::now(), ttl);
        let port = self
            .shared
            .socket
            .local_addr()
            .map(|addr| addr.port())
            .unwrap_or(REMOSA_PORT);
        let addresses: Vec<std::net::Ipv4Addr> = remosa_platform::netif::local_ipv4_networks()
            .iter()
            .map(|network| network.ip)
            .collect();
        Invite {
            addresses: invite::best_addresses(&addresses),
            url: invite::build_url(
                &self.shared.identity.public,
                &token,
                port,
                &self.shared.config.hostname,
                &addresses,
            ),
            expires_in: ttl,
        }
    }

    /// Fingerprints of every paired device.
    pub async fn paired_fingerprints(&self) -> Vec<String> {
        let state = self.shared.state.lock().await;
        state
            .pairing
            .paired_devices()
            .iter()
            .map(compute_fingerprint)
            .collect()
    }

    /// The public key of every paired device.
    pub async fn paired_keys(&self) -> Vec<[u8; 32]> {
        self.shared.state.lock().await.pairing.paired_devices()
    }

    /// Unpairs every device and ends their sessions. Returns how many were paired.
    pub async fn forget_all(&self) -> Result<usize, CryptoError> {
        let (count, releases) = {
            let mut state = self.shared.state.lock().await;
            let count = state.pairing.paired_count();
            state.pairing.forget_all()?;
            (count, state.sessions.clear())
        };
        self.shared.input.send_all(releases);
        Ok(count)
    }
}

impl Server {
    /// Loads (or creates) the identity, binds the socket and starts the worker
    /// threads. Nothing is served until [`run`](Self::run).
    pub async fn bind(
        config: ServerConfig,
        input: Box<dyn InputBackend>,
        clipboard: ClipboardFactory,
    ) -> Result<Self, ServerError> {
        let (private, public) =
            IdentityStore::load_or_generate(&config.config_dir.join("identity.key"))?;
        let pairing_store =
            PairingStore::load_or_default(config.config_dir.join("trusted_clients.json"));

        let socket = UdpSocket::bind(config.bind)
            .await
            .map_err(|e| bind_error(config.bind, &e))?;
        // Needed to send discovery broadcasts from this socket; not fatal if refused.
        let _ = socket.set_broadcast(true);
        if let Err(err) = socket2::SockRef::from(&socket).set_recv_buffer_size(RECEIVE_BUFFER_BYTES)
        {
            debug!("could not enlarge the receive buffer: {err}");
        }

        let backend_name = input.name();
        let shared = Shared {
            socket: Arc::new(socket),
            identity: Identity {
                private,
                public,
                fingerprint: compute_fingerprint(&public),
            },
            state: Mutex::new(State {
                pairing: Pairing::new(pairing_store, config.pairing, Instant::now()),
                sessions: SessionTable::new(config.max_sessions),
            }),
            input: InputWorker::spawn(input)?,
            clipboard: ClipboardHandle::spawn(clipboard)?,
            backend_name,
            config,
            wake: std::sync::Mutex::new(None),
            screen: OnceLock::new(),
            files: OnceLock::new(),
            asleep: Arc::default(),
        };
        Ok(Self {
            shared: Arc::new(shared),
        })
    }

    /// Lets paired phones see the screen.
    pub fn with_screen(self, open: ScreenFactory) -> Self {
        let _ = self.shared.screen.set(Screen::new(open));
        self
    }

    /// Lets paired phones look through the folders and open files.
    pub fn with_files(self, files: Arc<dyn Files>) -> Self {
        let _ = self.shared.files.set(files);
        self
    }

    pub fn handle(&self) -> ServerHandle {
        ServerHandle {
            shared: Arc::clone(&self.shared),
        }
    }

    pub fn local_addr(&self) -> io::Result<SocketAddr> {
        self.shared.socket.local_addr()
    }

    pub fn public_key(&self) -> [u8; 32] {
        self.shared.identity.public
    }

    pub fn fingerprint(&self) -> &str {
        &self.shared.identity.fingerprint
    }

    pub fn hostname(&self) -> &str {
        &self.shared.config.hostname
    }

    /// Name of the input backend in use, for the startup banner.
    pub fn input_backend_name(&self) -> &'static str {
        self.shared.backend_name
    }

    /// Serves until `shutdown` completes, then releases anything clients left
    /// held down and stops the worker threads.
    pub async fn run(self, shutdown: impl Future<Output = ()>) {
        let _power = watch_power(self.handle());
        let shared = self.shared;

        let mut tasks = vec![tokio::spawn(maintenance(Arc::clone(&shared)))];
        if shared.config.discovery {
            let port = shared.socket.local_addr().map_or(REMOSA_PORT, |a| a.port());
            tasks.push(tokio::spawn(discovery::run(
                Arc::clone(&shared.socket),
                shared.config.hostname.clone(),
                port,
                shared.config.announce_interval,
                Arc::clone(&shared.asleep),
            )));
        }

        let mut buf = vec![0u8; 65_535];
        tokio::pin!(shutdown);
        loop {
            tokio::select! {
                () = &mut shutdown => break,
                received = shared.socket.recv_from(&mut buf) => match received {
                    Ok((len, src)) => handle_packet(&shared, &buf[..len], src).await,
                    // On Windows an ICMP "port unreachable" for an earlier send surfaces
                    // as a failed receive. It says nothing about this datagram.
                    Err(err) if err.kind() == io::ErrorKind::ConnectionReset => {}
                    Err(err) => {
                        error!("receive failed: {err}");
                        tokio::time::sleep(Duration::from_millis(50)).await;
                    }
                },
            }
        }

        for task in &tasks {
            task.abort();
        }
        let releases = shared.state.lock().await.sessions.release_all();
        shared.input.send_all(releases);
        shared.input.shutdown();
    }
}

/// Has phones told when the computer goes to sleep, for as long as what this gives lives.
fn watch_power(server: ServerHandle) -> Option<power::Watch> {
    let runtime = tokio::runtime::Handle::current();
    power::watch(move |power| match power {
        Power::Sleeping => {
            info!("the computer goes to sleep");
            // Windows waits for this function to return before it sleeps.
            let _ = runtime.block_on(async {
                tokio::time::timeout(GOODBYE_LIMIT, server.going_to_sleep()).await
            });
        }
        Power::Awake => server.woke(),
    })
    .inspect_err(|error| warn!("phones will not be told when this computer sleeps: {error}"))
    .ok()
}

/// Periodic housekeeping: forgets idle sessions, releases keys and buttons that
/// a vanished client left held, and reports when the pairing window closes.
async fn maintenance(shared: Arc<Shared>) {
    let mut ticker = tokio::time::interval(shared.config.maintenance_interval);
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    let mut window_was_open = false;
    let mut rounds_asleep = 0;

    loop {
        ticker.tick().await;
        let now = Instant::now();

        // Windows says when it is awake again, but something may have kept it from sleeping at all.
        if shared.asleep.load(Ordering::SeqCst) {
            rounds_asleep += 1;
            if rounds_asleep >= STILL_AWAKE_AFTER {
                shared.asleep.store(false, Ordering::SeqCst);
            }
        } else {
            rounds_asleep = 0;
        }

        let (expired, releases, window_open) = {
            let mut state = shared.state.lock().await;
            let (expired, mut releases) = state
                .sessions
                .expire_idle(now, shared.config.session_idle_timeout);
            releases.extend(
                state
                    .sessions
                    .release_stale_holds(now, shared.config.held_input_timeout),
            );
            (
                expired,
                releases,
                state.pairing.is_open(now) && !state.pairing.accepts_any_device(),
            )
        };

        if expired > 0 {
            info!("{expired} idle session(s) closed");
        }
        if !releases.is_empty() {
            info!(
                "released {} key/button(s) left held by a device that went quiet",
                releases.len()
            );
            shared.input.send_all(releases);
        }
        if window_was_open && !window_open {
            info!(
                "pairing window closed; only paired devices can connect \
                 (to add one, use the 'pair' console command or restart with --pair)"
            );
        }
        window_was_open = window_open;
    }
}

async fn handle_packet(shared: &Arc<Shared>, packet: &[u8], src: SocketAddr) {
    let Some(&tag) = packet.first() else { return };
    if shared.asleep.load(Ordering::SeqCst) {
        return;
    }
    match tag {
        WIRE_DISCOVERY_PROBE => {
            if discovery::is_discovery_probe(packet) {
                debug!("discovery probe from {src}");
                let (tagged, raw) = discovery::pong_packets(&shared.config.hostname);
                let _ = shared.socket.send_to(&tagged, src).await;
                let _ = shared.socket.send_to(&raw, src).await;
            }
        }
        // Our own announcements, echoed back by broadcast/multicast loopback.
        WIRE_DISCOVERY_REPLY => {}
        b'T' if discovery::is_pong_echo(packet) => {}
        WIRE_PAIRING_INTRO_REQ => {
            // Public by design: the phone needs the key to authenticate this server.
            // It confers nothing: connecting still requires being paired.
            let mut reply = Vec::with_capacity(1 + 32);
            reply.push(WIRE_PAIRING_INTRO_RESP);
            reply.extend_from_slice(&shared.identity.public);
            match shared.socket.send_to(&reply, src).await {
                Ok(_) => debug!("sent pairing intro to {src}"),
                Err(err) => warn!("could not send pairing intro to {src}: {err}"),
            }
        }
        WIRE_HANDSHAKE_INIT => handshake(shared, packet, src).await,
        WIRE_TRANSPORT => transport(shared, packet, src).await,
        _ => debug!("unknown packet tag 0x{tag:02X} from {src}"),
    }
}

async fn handshake(shared: &Arc<Shared>, packet: &[u8], src: SocketAddr) {
    // The Diffie-Hellman work runs before the state lock is taken, so a flood of
    // handshakes cannot stall packets from connected clients.
    let HandshakeOutcome {
        reply,
        client_key,
        transport,
        payload: token,
    } = match NoiseResponder::new(shared.identity.private)
        .respond_handshake_with_payload(&packet[1..])
    {
        Ok(ok) => ok,
        Err(err) => {
            warn!("handshake from {src} failed: {err}");
            return;
        }
    };
    let device = compute_fingerprint(&client_key);
    let now = Instant::now();

    let (admission, save_error, releases) = {
        let mut state = shared.state.lock().await;
        // A phone that scanned the QR code carries its token inside the handshake.
        let (admission, save_error) = state.pairing.admit_with_token(&client_key, &token, now);
        let releases = if admission.is_allowed() {
            state
                .sessions
                .insert(src, Session::new(transport, client_key, now))
        } else {
            Vec::new()
        };
        (admission, save_error, releases)
    };
    shared.input.send_all(releases);

    if let Some(err) = save_error {
        warn!("device {device} connected but could not be saved as paired: {err}");
    }
    match admission {
        Admission::Known => info!("device {device} connected from {src}"),
        Admission::NewlyPaired => info!(
            "paired new device {device} ({src}). Pairing is closed again; \
             type 'pair' to add another."
        ),
        Admission::Rejected => {
            warn!(
                "refused {src}: device {device} has not been paired. Type 'pair' in this \
                 console (or start the server with --pair) to let it connect."
            );
            // Tell the phone now rather than leaving it to time out.
            let _ = shared.socket.send_to(&[WIRE_PAIRING_REJECTED], src).await;
            return;
        }
    }

    let mut out = Vec::with_capacity(1 + reply.len());
    out.push(WIRE_HANDSHAKE_RESP);
    out.extend_from_slice(&reply);
    let _ = shared.socket.send_to(&out, src).await;
}

async fn transport(shared: &Arc<Shared>, packet: &[u8], src: SocketAddr) {
    if packet.len() < MIN_TRANSPORT_PACKET {
        debug!(
            "transport packet from {src} too short ({} bytes)",
            packet.len()
        );
        return;
    }
    let nonce = u64::from_le_bytes(packet[1..9].try_into().expect("slice is 8 bytes"));
    let ciphertext = &packet[9..];

    let (message, key, files) = {
        let mut state = shared.state.lock().await;
        let Some(session) = state.sessions.get_mut(&src) else {
            debug!("transport packet from {src} without a session");
            return;
        };
        let plaintext = match session.transport.decrypt(nonce, ciphertext) {
            Ok(plaintext) => plaintext,
            Err(err) => {
                debug!("dropping packet from {src} (nonce {nonce}): {err}");
                return;
            }
        };
        // Only an authenticated packet counts as sign of life, so spoofed junk
        // cannot keep a dead session (and its held keys) alive.
        session.last_seen = Instant::now();
        match ClientMessage::decode(&plaintext) {
            Ok(message) => {
                session.held.observe(&message);
                (message, session.client_pubkey, Arc::clone(&session.files))
            }
            Err(err) => {
                debug!("undecodable message from {src}: {err}");
                return;
            }
        }
    };

    match message {
        ClientMessage::ClipboardSet(text) => shared.clipboard.set(text),
        ClientMessage::ClipboardGet => {
            // The clipboard can be slow; never make the receive loop wait on it.
            let shared = Arc::clone(shared);
            tokio::spawn(async move {
                let Some(text) = shared.clipboard.get().await else {
                    return;
                };
                let clipped = truncate_to_char_boundary(&text, MAX_CLIPBOARD_REPLY_BYTES);
                if clipped.len() < text.len() {
                    warn!(
                        "clipboard text is {} bytes; sending the first {} (a UDP datagram cannot carry more)",
                        text.len(),
                        clipped.len()
                    );
                }
                send_reply(
                    &shared,
                    src,
                    &ServerMessage::ClipboardData(clipped.to_owned()),
                )
                .await;
            });
        }
        // Now-playing metadata is not implemented yet: report "nothing playing".
        ClientMessage::NowPlayingQuery => {
            send_reply(
                shared,
                src,
                &ServerMessage::NowPlaying(NowPlayingState::default()),
            )
            .await;
        }
        ClientMessage::HostInfoQuery => {
            send_reply(
                shared,
                src,
                &ServerMessage::HostInfo(host_info(
                    shared.wake_addresses(),
                    shared.screen.get().is_some(),
                    shared.files.get().is_some(),
                    ending::can_hibernate(),
                )),
            )
            .await;
        }
        ClientMessage::ScreenWatch {
            max_width,
            monitor,
            view,
        } => {
            if let Some(screen) = shared.screen.get() {
                let wish = Wish {
                    max_width,
                    monitor,
                    view,
                };
                screen.watch(Viewer { addr: src, key }, wish, || screen_outbox(shared));
            }
        }
        ClientMessage::ScreenStop => {
            if let Some(screen) = shared.screen.get() {
                screen.stop(src);
            }
        }
        ClientMessage::ScreenAck {
            stream,
            highest,
            received,
        } => {
            if let Some(screen) = shared.screen.get() {
                screen.acknowledged(src, stream, highest, received);
            }
        }
        // A drive can be slow, so neither of these is waited for.
        ClientMessage::FilesList {
            request,
            offset,
            path,
        } => {
            if let Some(source) = shared.files.get().cloned() {
                let shared = Arc::clone(shared);
                tokio::spawn(async move {
                    let page = files.list(source, request, offset, path).await;
                    send_reply(&shared, src, &page).await;
                });
            }
        }
        ClientMessage::FileOpen { request, path } => {
            if let Some(source) = shared.files.get().cloned() {
                let shared = Arc::clone(shared);
                tokio::spawn(async move {
                    let opened = files.open(source, request, path).await;
                    send_reply(&shared, src, &opened).await;
                });
            }
        }
        // Windows ends the programs, this one too, without a word about it. The phone must know, or it would go on
        // calling a computer that is off. Sleep needs no such care: Windows says when it comes to that.
        ClientMessage::LaunchAction(SystemAction::ShutDown | SystemAction::Restart) => {
            let server = ServerHandle {
                shared: Arc::clone(shared),
            };
            tokio::spawn(async move {
                let _ = tokio::time::timeout(GOODBYE_LIMIT, server.going_to_sleep()).await;
                server.shared.input.send(message);
            });
        }
        other => shared.input.send(other),
    }
}

/// What this server tells a phone about itself: the OS it runs on, the features
/// it offers (so the app can hide what is not implemented), its version, and how to wake it.
pub fn host_info(wake: Vec<MacAddress>, screen: bool, files: bool, hibernate: bool) -> HostInfo {
    let mut offered = capabilities::CLIPBOARD | capabilities::CLOSE_WINDOW | capabilities::POWER;
    if hibernate {
        offered |= capabilities::HIBERNATE;
    }
    if screen {
        offered |= capabilities::SCREEN;
    }
    if files {
        offered |= capabilities::FILES;
    }
    HostInfo {
        os: HostOs::Windows,
        // Now-playing metadata is not implemented yet, so it is not advertised.
        capabilities: offered,
        version: parse_version(env!("CARGO_PKG_VERSION")),
        wake,
    }
}

/// `"2.1.7"` -> `(2, 1, 7)`. Pre-release suffixes (`2.1.7-rc1`) are ignored and
/// missing or oversized components saturate, so this never panics.
fn parse_version(version: &str) -> (u8, u8, u8) {
    let mut parts = version
        .split(|c: char| !c.is_ascii_digit())
        .filter(|part| !part.is_empty())
        .map(|part| {
            part.parse::<u32>()
                .map_or(u8::MAX, |n| u8::try_from(n).unwrap_or(u8::MAX))
        });
    (
        parts.next().unwrap_or(0),
        parts.next().unwrap_or(0),
        parts.next().unwrap_or(0),
    )
}

/// `[WIRE_TRANSPORT][nonce: u64 LE][ciphertext]`
pub fn frame_transport(nonce: u64, ciphertext: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(1 + 8 + ciphertext.len());
    out.push(WIRE_TRANSPORT);
    out.extend_from_slice(&nonce.to_le_bytes());
    out.extend_from_slice(ciphertext);
    out
}

/// How the thread that reads the screen sends what it has. It keeps the server from being neither stopped nor
/// forgotten: once the server is gone, there is nobody to send to.
fn screen_outbox(shared: &Arc<Shared>) -> Outbox {
    let runtime = tokio::runtime::Handle::current();
    let server = Arc::downgrade(shared);
    Box::new(move |dst, messages| {
        let Some(shared) = server.upgrade() else {
            return false;
        };
        runtime.block_on(async {
            let mut datagrams = Vec::with_capacity(messages.len());
            {
                let state = shared.state.lock().await;
                let Some(session) = state.sessions.get(&dst) else {
                    return false;
                };
                for message in &messages {
                    let mut plain = BytesMut::new();
                    if message.encode(&mut plain).is_err() {
                        continue;
                    }
                    match session.transport.encrypt(&plain) {
                        Ok((nonce, ciphertext)) => {
                            datagrams.push(frame_transport(nonce, &ciphertext));
                        }
                        Err(err) => {
                            warn!("could not encrypt the picture for {dst}: {err}");
                            return false;
                        }
                    }
                }
            }
            for datagram in datagrams {
                let _ = shared.socket.send_to(&datagram, dst).await;
            }
            true
        })
    })
}

async fn send_reply(shared: &Shared, dst: SocketAddr, message: &ServerMessage) {
    let mut plain = BytesMut::new();
    if let Err(err) = message.encode(&mut plain) {
        warn!("could not encode reply for {dst}: {err}");
        return;
    }
    let datagram = {
        let state = shared.state.lock().await;
        let Some(session) = state.sessions.get(&dst) else {
            return;
        };
        match session.transport.encrypt(&plain) {
            Ok((nonce, ciphertext)) => frame_transport(nonce, &ciphertext),
            Err(err) => {
                warn!("could not encrypt reply for {dst}: {err}");
                return;
            }
        }
    };
    let _ = shared.socket.send_to(&datagram, dst).await;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transport_frames_carry_tag_nonce_then_ciphertext() {
        let frame = frame_transport(0x0102_0304_0506_0708, &[0xAA, 0xBB]);
        assert_eq!(
            frame,
            vec![WIRE_TRANSPORT, 8, 7, 6, 5, 4, 3, 2, 1, 0xAA, 0xBB],
            "nonce is little-endian"
        );
    }

    #[test]
    fn version_strings_become_triplets() {
        assert_eq!(parse_version("2.1.7"), (2, 1, 7));
        assert_eq!(parse_version("2.0.0"), (2, 0, 0));
        assert_eq!(parse_version("3.4.5-rc.1"), (3, 4, 5));
        assert_eq!(parse_version("1.2"), (1, 2, 0));
        assert_eq!(parse_version(""), (0, 0, 0));
        assert_eq!(parse_version("999.1000.70000"), (255, 255, 255));
    }

    #[test]
    fn host_info_reports_this_build() {
        let info = host_info(vec![[1, 2, 3, 4, 5, 6]], true, true, true);
        assert!(info.supports(capabilities::SCREEN));
        assert!(!host_info(vec![], false, true, true).supports(capabilities::SCREEN));
        assert!(info.supports(capabilities::FILES));
        assert!(!host_info(vec![], true, false, true).supports(capabilities::FILES));
        assert!(info.supports(capabilities::POWER));
        assert!(info.supports(capabilities::HIBERNATE));
        let no_hibernation = host_info(vec![], true, true, false);
        assert!(no_hibernation.supports(capabilities::POWER));
        assert!(!no_hibernation.supports(capabilities::HIBERNATE));
        assert!(info.supports(capabilities::CLOSE_WINDOW));
        assert_eq!(info.wake, vec![[1, 2, 3, 4, 5, 6]]);
        assert_eq!(info.os, HostOs::Windows);
        assert!(info.supports(capabilities::CLIPBOARD));
        assert!(
            !info.supports(capabilities::NOW_PLAYING),
            "not implemented yet"
        );
        assert_eq!(info.version, parse_version(env!("CARGO_PKG_VERSION")));
    }

    #[test]
    fn bind_errors_explain_the_likely_cause() {
        let addr: SocketAddr = "0.0.0.0:27631".parse().unwrap();
        let busy = bind_error(addr, &io::Error::from(io::ErrorKind::AddrInUse)).to_string();
        assert!(
            busy.contains("27631") && busy.contains("already running"),
            "{busy}"
        );
        let denied =
            bind_error(addr, &io::Error::from(io::ErrorKind::PermissionDenied)).to_string();
        assert!(denied.contains("elevated"), "{denied}");
    }

    #[test]
    fn default_config_is_locked_down_after_first_run() {
        let config = ServerConfig::new(PathBuf::from("x"));
        assert_eq!(config.bind.port(), REMOSA_PORT);
        assert!(matches!(config.pairing, PairingMode::WhenUnpaired(_)));
        assert!(config.held_input_timeout < config.session_idle_timeout);
    }
}
