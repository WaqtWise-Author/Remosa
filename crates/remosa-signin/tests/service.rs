//! The service from one end to the other: the tray program's connection, the service, the helper, and a phone on the
//! network, over real pipes and sockets. Only the computer is a stand-in: these tests say what its screen shows, and
//! the helper's typing is written down instead of done.

use remosa_crypto::{generate_keypair, IdentityStore, NoiseInitiator, NoiseTransport};
use remosa_platform::pipe::Access;
use remosa_platform::session::Scene;
use remosa_platform::{InputBackend, InputCall, PlatformError, RecordingBackend};
use remosa_protocol::*;
use remosa_server::input::apply;
use remosa_server::server::frame_transport;
use remosa_signin::client::{Link, Service, State};
use remosa_signin::keeper::{self, Config, Helper, Machine, Nudge};
use remosa_signin::store::{Share, Store};
use remosa_signin::wire::{self, Request, Status, WIRE_VERSION};
use remosa_signin::{helper, policy};
use std::io;
use std::os::windows::io::BorrowedHandle;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::windows::named_pipe::ClientOptions;
use tokio::net::UdpSocket;
use tokio::sync::Notify;
use tokio::task::JoinHandle;

const WAIT: Duration = Duration::from_secs(5);
/// Long enough for something that should not happen to happen.
const QUIET: Duration = Duration::from_millis(400);

async fn until(what: &str, mut done: impl FnMut() -> bool) {
    let deadline = tokio::time::Instant::now() + WAIT;
    while !done() {
        assert!(tokio::time::Instant::now() < deadline, "waited for: {what}");
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
}

// ── The computer ─────────────────────────────────────────────────────────

struct Computer {
    scene: Mutex<Scene>,
    typed: RecordingBackend,
    /// Sessions a helper was started in.
    started: Mutex<Vec<u32>>,
    running: Arc<AtomicUsize>,
}

struct Thread {
    over: Arc<AtomicBool>,
}

impl Helper for Thread {
    fn id(&self) -> u32 {
        // The helper of these tests is a thread of this very process.
        std::process::id()
    }
    fn is_running(&self) -> bool {
        !self.over.load(Ordering::SeqCst)
    }
}

impl Machine for Computer {
    fn scene(&self) -> Scene {
        *self.scene.lock().unwrap()
    }

    fn start_helper(&self, session: u32, pipe: &str) -> io::Result<Box<dyn Helper>> {
        self.started.lock().unwrap().push(session);
        let over = Arc::new(AtomicBool::new(false));
        let (pipe, typed) = (pipe.to_owned(), self.typed.clone());
        let (ended, running) = (Arc::clone(&over), Arc::clone(&self.running));
        running.fetch_add(1, Ordering::SeqCst);
        std::thread::spawn(move || {
            let _ = helper::run(&pipe, Box::new(typed));
            running.fetch_sub(1, Ordering::SeqCst);
            ended.store(true, Ordering::SeqCst);
        });
        Ok(Box::new(Thread { over }))
    }
}

// ── The service ──────────────────────────────────────────────────────────

struct Running {
    computer: Arc<Computer>,
    pipe: String,
    folder: PathBuf,
    nudge: Nudge,
    stop: Arc<Notify>,
    task: Option<JoinHandle<io::Result<()>>>,
}

fn config(pipe: &str, folder: PathBuf) -> Config {
    Config {
        pipe: pipe.to_owned(),
        access: Access::signed_in_people().unwrap(),
        // Not `system_only`: the tests do not run as the system.
        helper_access: Access::signed_in_people().unwrap(),
        store: Store::new(folder),
        release: "9.8.7".into(),
        discovery: false,
    }
}

impl Running {
    async fn start(name: &str, scene: Scene) -> Self {
        Self::start_with(name, scene, None).await
    }

    async fn start_with(name: &str, scene: Scene, share: Option<&Share>) -> Self {
        // Shown only for a test that fails.
        let _ = tracing_subscriber::fmt().with_test_writer().try_init();
        let unique = format!("{name}-{}", std::process::id());
        let pipe = format!(r"\\.\pipe\RemosaTest-{unique}");
        let folder = std::env::temp_dir().join(format!("remosa-signin-{unique}"));
        let _ = std::fs::remove_dir_all(&folder);
        if let Some(share) = share {
            Store::new(folder.clone()).save(share).unwrap();
        }
        let computer = Arc::new(Computer {
            scene: Mutex::new(scene),
            typed: RecordingBackend::new(),
            started: Mutex::default(),
            running: Arc::default(),
        });
        let (nudge, stop) = (Nudge::default(), Arc::new(Notify::new()));
        let task = tokio::spawn(keeper::run(
            computer.clone(),
            config(&pipe, folder.clone()),
            nudge.clone(),
            stop.clone(),
        ));
        Self {
            computer,
            pipe,
            folder,
            nudge,
            stop,
            task: Some(task),
        }
    }

    /// The screen changes, and Windows tells the service so.
    fn show(&self, scene: Scene) {
        *self.computer.scene.lock().unwrap() = scene;
        self.nudge.nudge();
    }

    fn typed(&self) -> Vec<InputCall> {
        self.computer.typed.calls().lock().unwrap().clone()
    }

    fn helpers(&self) -> usize {
        self.computer.running.load(Ordering::SeqCst)
    }

    async fn stop(&mut self) {
        self.stop.notify_one();
        tokio::time::timeout(WAIT, self.task.take().unwrap())
            .await
            .expect("the service stops")
            .unwrap()
            .unwrap();
    }
}

impl Drop for Running {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.folder);
    }
}

// ── The tray program ─────────────────────────────────────────────────────

struct Facts {
    installed: AtomicBool,
    genuine: bool,
}

impl Service for Facts {
    fn is_installed(&self) -> bool {
        self.installed.load(Ordering::SeqCst)
    }
    fn made(&self, _: BorrowedHandle<'_>) -> bool {
        self.genuine
    }
}

fn installed() -> Arc<Facts> {
    Arc::new(Facts {
        installed: AtomicBool::new(true),
        genuine: true,
    })
}

async fn connected(service: &Running) -> Link {
    let link = Link::start(service.pipe.clone(), installed());
    let mut looked = 0;
    until("the tray program to connect", || {
        looked += 1;
        if looked % 20 == 0 {
            link.look_again();
        }
        matches!(link.state(), State::Connected { .. })
    })
    .await;
    link
}

/// What `SendInput` is like for the tray program: it works, or the sign-in page is in the way.
struct Desk {
    blocked: Arc<AtomicBool>,
    typed: RecordingBackend,
}

macro_rules! on_the_desk {
    ($($name:ident($($arg:ident: $type:ty),*);)*) => {$(
        fn $name(&mut self, $($arg: $type),*) -> Result<(), PlatformError> {
            if self.blocked.load(Ordering::SeqCst) {
                return Err(PlatformError::SecureDesktop);
            }
            self.typed.$name($($arg),*)
        }
    )*};
}

impl InputBackend for Desk {
    fn name(&self) -> &'static str {
        "desk"
    }
    on_the_desk! {
        mouse_move(dx: i16, dy: i16);
        pointer_to(monitor: u8, x: u16, y: u16);
        mouse_button(button: MouseButtonKind, pressed: bool);
        scroll(delta: i16);
        key(usage: u16, mods: u8, pressed: bool);
        text(text: &str);
        media(action: MediaAction);
        volume(direction: VolumeDirection);
        launch(action: SystemAction);
        lock_screen();
    }
}

fn desk() -> (Desk, Arc<AtomicBool>, RecordingBackend) {
    let (blocked, typed) = (Arc::new(AtomicBool::new(false)), RecordingBackend::new());
    (
        Desk {
            blocked: blocked.clone(),
            typed: typed.clone(),
        },
        blocked,
        typed,
    )
}

fn text(text: &str) -> ClientMessage {
    ClientMessage::TextInput(text.into())
}

// ── A phone ──────────────────────────────────────────────────────────────

struct Phone {
    socket: UdpSocket,
    port: u16,
    transport: NoiseTransport,
}

impl Phone {
    /// Connects, or says what the PC answered instead.
    async fn connect(port: u16, pc: [u8; 32], private: [u8; 32]) -> Result<Self, Option<u8>> {
        let socket = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let (hello, handshake) = NoiseInitiator::new(private, pc).start_handshake().unwrap();
        let mut packet = vec![WIRE_HANDSHAKE_INIT];
        packet.extend(hello);
        let mut answer = vec![0; 2048];
        let _ = socket.send_to(&packet, ("127.0.0.1", port)).await;
        let read = tokio::time::timeout(QUIET, socket.recv_from(&mut answer)).await;
        let Ok(Ok((length, _))) = read else {
            return Err(None);
        };
        if answer[0] != WIRE_HANDSHAKE_RESP {
            return Err(Some(answer[0]));
        }
        let transport = NoiseInitiator::finish_handshake(handshake, &answer[1..length]).unwrap();
        Ok(Self {
            socket,
            port,
            transport,
        })
    }

    async fn connect_soon(port: u16, pc: [u8; 32], private: [u8; 32]) -> Self {
        for _ in 0..20 {
            if let Ok(phone) = Self::connect(port, pc, private).await {
                return phone;
            }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
        panic!("the phone could not connect");
    }

    async fn send(&self, message: ClientMessage) {
        let mut plain = bytes::BytesMut::new();
        message.encode(&mut plain).unwrap();
        let (nonce, sealed) = self.transport.encrypt(&plain).unwrap();
        self.socket
            .send_to(&frame_transport(nonce, &sealed), ("127.0.0.1", self.port))
            .await
            .unwrap();
    }
}

struct Keys {
    share: Share,
    /// What the phone knows the PC by.
    pc: [u8; 32],
    phone: [u8; 32],
}

async fn keys() -> Keys {
    let (identity, _) = generate_keypair().unwrap();
    let (phone, phone_public) = generate_keypair().unwrap();
    let port = UdpSocket::bind("0.0.0.0:0")
        .await
        .unwrap()
        .local_addr()
        .unwrap()
        .port();
    Keys {
        share: Share {
            identity,
            port,
            phones: vec![phone_public],
        },
        pc: IdentityStore::derive_public_key(&identity).unwrap(),
        phone,
    }
}

// ── Locked, with somebody signed in ──────────────────────────────────────

#[tokio::test(flavor = "multi_thread")]
async fn a_pin_typed_on_the_phone_reaches_the_sign_in_page() {
    let mut service = Running::start("pin", Scene::Locked(1)).await;
    let link = connected(&service).await;
    let (desk, blocked, at_the_desk) = desk();
    let mut input = link.behind(Box::new(desk));

    // The lock screen's picture is an ordinary program's: the tray program types there itself.
    apply(input.as_mut(), &text("a")).unwrap().unwrap();
    // The page with the PIN is not.
    blocked.store(true, Ordering::SeqCst);
    let sent = [
        text("1234"),
        ClientMessage::KeyPress {
            keycode: 0x28,
            mods: 0,
        },
        ClientMessage::KeyRelease {
            keycode: 0x28,
            mods: 0,
        },
        ClientMessage::MouseMove { dx: 3, dy: -4 },
    ];
    for message in &sent {
        apply(input.as_mut(), message).unwrap().unwrap();
    }

    until("the PIN", || service.typed().len() == 4).await;
    assert_eq!(service.typed()[0], InputCall::Text("1234".into()));
    assert_eq!(service.typed()[3], InputCall::MouseMove(3, -4));
    assert_eq!(
        *at_the_desk.calls().lock().unwrap(),
        [InputCall::Text("a".into())]
    );
    assert_eq!(*service.computer.started.lock().unwrap(), [1]);
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn a_prompt_for_an_administrator_is_never_answered() {
    // Somebody is using the computer, and the system's own page is showing all the same: that is such a prompt.
    let mut service = Running::start("uac", Scene::InUse(1)).await;
    let link = connected(&service).await;
    let (desk, blocked, _) = desk();
    blocked.store(true, Ordering::SeqCst);
    let mut input = link.behind(Box::new(desk));
    for _ in 0..5 {
        let _ = apply(input.as_mut(), &text("y"));
    }
    tokio::time::sleep(QUIET).await;
    assert_eq!(service.typed(), []);
    assert_eq!(service.helpers(), 0, "there is not even a helper");
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn unlocking_ends_the_typing_at_once_even_before_windows_says_so() {
    let mut service = Running::start("unlock", Scene::Locked(1)).await;
    let link = connected(&service).await;
    let (desk, blocked, _) = desk();
    blocked.store(true, Ordering::SeqCst);
    let mut input = link.behind(Box::new(desk));
    apply(input.as_mut(), &text("1")).unwrap().unwrap();
    until("the first key", || service.typed().len() == 1).await;

    // No nudge.
    *service.computer.scene.lock().unwrap() = Scene::InUse(1);
    tokio::time::sleep(Duration::from_millis(150)).await;
    let _ = apply(input.as_mut(), &text("2"));
    until("the helper to end", || service.helpers() == 0).await;
    assert_eq!(service.typed().len(), 1);

    // And locking it again brings a new one.
    service.show(Scene::Locked(1));
    until("another helper", || service.helpers() == 1).await;
    tokio::time::sleep(Duration::from_millis(150)).await;
    let _ = apply(input.as_mut(), &text("3"));
    until("the last key", || service.typed().len() == 2).await;
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn only_keys_text_and_the_mouse_are_passed_on() {
    let mut service = Running::start("launch", Scene::Locked(1)).await;
    let link = connected(&service).await;
    let (desk, blocked, _) = desk();
    blocked.store(true, Ordering::SeqCst);
    let mut input = link.behind(Box::new(desk));
    for message in [
        ClientMessage::LaunchAction(SystemAction::Browser),
        ClientMessage::LockScreen,
        ClientMessage::VolumeCmd(VolumeDirection::Up),
    ] {
        let outcome = apply(input.as_mut(), &message).unwrap();
        assert!(matches!(outcome, Err(PlatformError::SecureDesktop)));
    }

    // Another program that talks to the service itself gets no further.
    let mut pipe = ClientOptions::new().open(&service.pipe);
    if let Err(error) = &pipe {
        // The right to open it does not include making more of it, which is what `ClientOptions` asks for.
        assert_eq!(error.kind(), io::ErrorKind::PermissionDenied);
        let file = remosa_platform::pipe::open(&service.pipe, true).unwrap();
        use std::os::windows::io::IntoRawHandle;
        // SAFETY: an open pipe, made for overlapped use, that nothing else owns.
        pipe = unsafe {
            tokio::net::windows::named_pipe::NamedPipeClient::from_raw_handle(
                file.into_raw_handle(),
            )
        };
    }
    let mut pipe = pipe.unwrap();
    let browser = ClientMessage::LaunchAction(SystemAction::Browser);
    assert!(!policy::may_type(&browser));
    for request in [
        Request::Hello(WIRE_VERSION),
        Request::Input(browser),
        Request::Input(text("x")),
    ] {
        wire::write(&mut pipe, &request.encode().unwrap())
            .await
            .unwrap();
    }
    assert_eq!(Status::read(&mut pipe).await.unwrap().release, "9.8.7");
    until("the text", || !service.typed().is_empty()).await;
    assert_eq!(service.typed(), [InputCall::Text("x".into())]);
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn a_program_that_speaks_another_version_is_told_so_and_not_obeyed() {
    let mut service = Running::start("version", Scene::Locked(1)).await;
    until("the helper", || service.helpers() == 1).await;
    let file = remosa_platform::pipe::open(&service.pipe, false).unwrap();
    let mut file = file;
    use std::io::Write;
    for request in [Request::Hello(WIRE_VERSION + 1), Request::Input(text("x"))] {
        file.write_all(&request.encode().unwrap()).unwrap();
    }
    tokio::time::sleep(QUIET).await;
    assert_eq!(service.typed(), []);
    service.stop().await;
}

// ── The tray program's connection ────────────────────────────────────────

#[tokio::test(flavor = "multi_thread")]
async fn a_program_that_took_the_pipes_name_is_not_given_what_people_type() {
    let mut service = Running::start("squatter", Scene::Locked(1)).await;
    until("the helper", || service.helpers() == 1).await;
    let link = Link::start(
        service.pipe.clone(),
        Arc::new(Facts {
            installed: AtomicBool::new(true),
            genuine: false,
        }),
    );
    assert!(matches!(link.settled(WAIT).await, State::Unreachable(_)));
    let (desk, blocked, _) = desk();
    blocked.store(true, Ordering::SeqCst);
    let mut input = link.behind(Box::new(desk));
    let outcome = apply(input.as_mut(), &text("1234")).unwrap();
    assert!(matches!(outcome, Err(PlatformError::SecureDesktop)));
    tokio::time::sleep(QUIET).await;
    assert_eq!(service.typed(), []);
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn without_the_service_nothing_changes_and_installing_it_is_noticed() {
    let facts = Arc::new(Facts {
        installed: AtomicBool::new(false),
        genuine: true,
    });
    let mut service = Running::start("later", Scene::Locked(1)).await;
    let link = Link::start(service.pipe.clone(), facts.clone());
    assert_eq!(link.settled(WAIT).await, State::NotInstalled);

    let (desk, blocked, at_the_desk) = desk();
    let mut input = link.behind(Box::new(desk));
    apply(input.as_mut(), &text("a")).unwrap().unwrap();
    assert_eq!(at_the_desk.calls().lock().unwrap().len(), 1);
    blocked.store(true, Ordering::SeqCst);
    assert!(apply(input.as_mut(), &text("b")).unwrap().is_err());

    facts.installed.store(true, Ordering::SeqCst);
    link.look_again();
    until("the connection", || {
        link.state()
            == State::Connected {
                release: "9.8.7".into(),
                usable: true,
            }
    })
    .await;

    // The service going away is noticed too.
    service.stop().await;
    until("the end of it", || {
        matches!(link.state(), State::Unreachable(_))
    })
    .await;
}

#[tokio::test(flavor = "multi_thread")]
async fn the_service_keeps_what_the_tray_program_hands_over() {
    let keys = keys().await;
    let mut service = Running::start("share", Scene::InUse(1)).await;
    let store = Store::new(service.folder.clone());
    // Before the connection is there, and again after a change.
    let link = Link::start(service.pipe.clone(), installed());
    link.share(keys.share.clone());
    until("the phones", || store.load() == Some(keys.share.clone())).await;
    link.share(Share {
        phones: vec![],
        ..keys.share
    });
    until("nothing kept", || {
        store.load().is_none() && !service.folder.exists()
    })
    .await;
    service.stop().await;
}

// ── Before anybody has signed in ─────────────────────────────────────────

#[tokio::test(flavor = "multi_thread")]
async fn after_a_start_a_paired_phone_types_the_pin_and_then_the_tray_program_takes_over() {
    let keys = keys().await;
    let port = keys.share.port;
    let mut service =
        Running::start_with("start", Scene::NobodySignedIn(1), Some(&keys.share)).await;

    let phone = Phone::connect_soon(port, keys.pc, keys.phone).await;
    phone.send(text("1234")).await;
    phone
        .send(ClientMessage::LaunchAction(SystemAction::Browser))
        .await;
    phone
        .send(ClientMessage::KeyPress {
            keycode: 0x28,
            mods: 0,
        })
        .await;
    until("the PIN", || service.typed().len() >= 2).await;
    assert_eq!(service.typed()[0], InputCall::Text("1234".into()));
    assert!(matches!(
        service.typed()[1],
        InputCall::Key { usage: 0x28, .. }
    ));

    // Signed in: the port is free for the tray program.
    service.show(Scene::InUse(1));
    let mut free = false;
    for _ in 0..100 {
        free = UdpSocket::bind(("0.0.0.0", port)).await.is_ok();
        if free {
            break;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    assert!(free, "the port is let go of");

    // Signed out: the service is there again.
    service.show(Scene::NobodySignedIn(2));
    Phone::connect_soon(port, keys.pc, keys.phone).await;
    assert_eq!(*service.computer.started.lock().unwrap(), [1, 2]);
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn a_phone_that_is_not_paired_cannot_pair_at_the_sign_in_screen() {
    let keys = keys().await;
    let mut service =
        Running::start_with("stranger", Scene::NobodySignedIn(1), Some(&keys.share)).await;
    Phone::connect_soon(keys.share.port, keys.pc, keys.phone).await;
    let (stranger, _) = generate_keypair().unwrap();
    let refused = Phone::connect(keys.share.port, keys.pc, stranger).await;
    assert_eq!(refused.err(), Some(Some(WIRE_PAIRING_REJECTED)));
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn a_tray_program_that_is_running_keeps_the_phone_to_itself() {
    let keys = keys().await;
    let port = keys.share.port;
    let mut service =
        Running::start_with("yield", Scene::NobodySignedIn(1), Some(&keys.share)).await;
    Phone::connect_soon(port, keys.pc, keys.phone).await;

    // It connects before it opens the port, which the service then lets go of.
    let link = connected(&service).await;
    let mut free = None;
    for _ in 0..100 {
        free = UdpSocket::bind(("0.0.0.0", port)).await.ok();
        if free.is_some() {
            break;
        }
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
    assert!(free.is_some(), "the port is let go of");
    drop(free);

    // What it passes on is typed on the page that is showing.
    let (desk, blocked, _) = desk();
    blocked.store(true, Ordering::SeqCst);
    let mut input = link.behind(Box::new(desk));
    apply(input.as_mut(), &text("5")).unwrap().unwrap();
    until("the key", || service.typed().len() == 1).await;

    drop((input, link));
    Phone::connect_soon(port, keys.pc, keys.phone).await;
    service.stop().await;
}

#[tokio::test(flavor = "multi_thread")]
async fn with_no_phone_paired_nothing_listens() {
    let keys = keys().await;
    let mut service = Running::start("empty", Scene::NobodySignedIn(1)).await;
    until("the helper", || service.helpers() == 1).await;
    tokio::time::sleep(QUIET).await;
    assert!(UdpSocket::bind(("0.0.0.0", keys.share.port)).await.is_ok());
    assert!(!service.folder.exists(), "and no identity is made up");
    service.stop().await;
}

/// Wine, on which these tests can run too, lets a second program make the "first" pipe of a name.
fn on_wine() -> bool {
    use std::ffi::{c_char, c_void};
    #[link(name = "kernel32")]
    extern "system" {
        fn GetModuleHandleA(name: *const c_char) -> *mut c_void;
        fn GetProcAddress(module: *mut c_void, name: *const c_char) -> *const c_void;
    }
    // SAFETY: both names are zero-terminated, and ntdll is part of every process.
    unsafe {
        let ntdll = GetModuleHandleA(c"ntdll.dll".as_ptr());
        !GetProcAddress(ntdll, c"wine_get_version".as_ptr()).is_null()
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn a_second_service_does_not_share_the_pipe() {
    if on_wine() {
        return;
    }
    let mut service = Running::start("second", Scene::InUse(1)).await;
    connected(&service).await;
    let again = keeper::run(
        service.computer.clone(),
        config(&service.pipe, service.folder.clone()),
        Nudge::default(),
        Arc::default(),
    );
    let outcome = tokio::time::timeout(WAIT, again).await.expect("at once");
    assert!(outcome.is_err());
    service.stop().await;
}
