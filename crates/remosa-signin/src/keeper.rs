//! What the service does all day: watches what the computer's screen is showing, keeps a helper on the sign-in page
//! while there is one, passes on to it what tray programs send, and serves phones itself while nobody has signed in.

use crate::messages::Messages;
use crate::policy;
use crate::store::Store;
use crate::wire::{self, Request, Status, WIRE_VERSION};
use remosa_platform::pipe::{self, Access};
use remosa_platform::session::Scene;
use remosa_platform::PlatformError;
use remosa_protocol::ClientMessage;
use remosa_server::{PairingMode, Server, ServerConfig};
use std::io;
use std::os::windows::io::AsHandle;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::net::windows::named_pipe::{NamedPipeServer, PipeMode, ServerOptions};
use tokio::sync::{mpsc, Notify};
use tokio::task::{JoinHandle, JoinSet};
use tracing::{info, warn};

/// How often the screen is looked at when Windows has not said that it changed.
const LOOK_EVERY: Duration = Duration::from_secs(1);

/// How old an answer about the screen may be when something is about to be typed.
const FRESH: Duration = Duration::from_millis(100);

/// How long a helper has to open its pipe.
const HELPER_PATIENCE: Duration = Duration::from_secs(10);

/// How long to wait before starting another helper after one that ended by itself.
const HELPER_AGAIN: Duration = Duration::from_secs(5);

/// How long the stand-in has to let go of held keys before it is dropped regardless.
const STAND_IN_PATIENCE: Duration = Duration::from_secs(3);

/// Tray programs that can be connected at once: one for each person signed in, and then some.
const MOST_CLIENTS: usize = 16;

/// What waits for a helper that is still starting.
const QUEUE: usize = 1024;

/// The computer, as far as the service needs it.
pub trait Machine: Send + Sync + 'static {
    fn scene(&self) -> Scene;
    /// Starts a helper on the sign-in page of `session`, which is to open the pipe called `pipe`.
    fn start_helper(&self, session: u32, pipe: &str) -> io::Result<Box<dyn Helper>>;
}

/// A helper that was started. Dropping it ends it.
pub trait Helper: Send {
    fn id(&self) -> u32;
    fn is_running(&self) -> bool;
}

pub struct Config {
    /// The pipe tray programs connect to, and who may.
    pub pipe: String,
    pub access: Access,
    /// Who may open the pipe to the helper.
    pub helper_access: Access,
    pub store: Store,
    /// The release this service says it is from.
    pub release: String,
    /// Whether the stand-in announces itself on the network.
    pub discovery: bool,
}

/// Tells the running service that something about the screen changed, so that it looks at once.
#[derive(Clone, Default)]
pub struct Nudge(Arc<Notify>);

impl Nudge {
    pub fn nudge(&self) {
        self.0.notify_one();
    }
}

struct Shared {
    machine: Arc<dyn Machine>,
    config: Config,
    nudge: Nudge,
    scene: Mutex<(Instant, Scene)>,
    to_helper: Mutex<Option<mpsc::Sender<ClientMessage>>>,
    /// Tray programs that are connected.
    trays: AtomicUsize,
}

impl Shared {
    /// What the screen shows, asked again if the last answer is older than `fresh`.
    fn scene(&self, fresh: Duration) -> Scene {
        let mut known = self.scene.lock().unwrap();
        if known.0.elapsed() >= fresh {
            *known = (Instant::now(), self.machine.scene());
        }
        known.1
    }

    /// Types `message` on the sign-in page, if that is allowed now.
    fn type_message(&self, message: ClientMessage) -> Result<(), PlatformError> {
        let refused = |why: &str| Err(PlatformError::Os(why.to_owned()));
        if !policy::may_type(&message) {
            return refused("the sign-in page takes only the keyboard and the mouse");
        }
        if policy::typing_session(self.scene(FRESH)).is_none() {
            return refused("the sign-in page is not showing");
        }
        match self.to_helper.lock().unwrap().as_ref() {
            Some(helper) if helper.try_send(message).is_ok() => Ok(()),
            _ => refused("the helper on the sign-in page is not there yet"),
        }
    }
}

/// Runs until `stop` is told. The error is that the pipe could not be made: another program holds its name, or the
/// service is running already.
pub async fn run(
    machine: Arc<dyn Machine>,
    config: Config,
    nudge: Nudge,
    stop: Arc<Notify>,
) -> io::Result<()> {
    let scene = machine.scene();
    let shared = Arc::new(Shared {
        machine,
        config,
        nudge,
        scene: Mutex::new((Instant::now(), scene)),
        to_helper: Mutex::new(None),
        trays: AtomicUsize::new(0),
    });
    let first = make_pipe(
        &shared.config.pipe,
        &shared.config.access,
        true,
        MOST_CLIENTS,
    )?;
    let clients = tokio::spawn(accept(Arc::clone(&shared), first));

    let mut helper: Option<RunningHelper> = None;
    let mut stand_in: Option<StandIn> = None;
    let mut last = None;
    let mut not_before = Instant::now();
    let mut trouble = Trouble::default();
    loop {
        let scene = shared.scene(Duration::ZERO);
        if last != Some(scene) {
            info!("the screen: {scene:?}");
            last = Some(scene);
        }

        let session = policy::typing_session(scene);
        if let Some(running) = &helper {
            let elsewhere = Some(running.session) != session;
            if elsewhere || !running.is_running() {
                if !elsewhere {
                    warn!("the helper ended by itself");
                    not_before = Instant::now() + HELPER_AGAIN;
                }
                *shared.to_helper.lock().unwrap() = None;
                helper = None;
            }
        }
        if let (None, Some(session)) = (&helper, session) {
            if Instant::now() >= not_before {
                match RunningHelper::start(&shared, session) {
                    Ok(started) => helper = Some(started),
                    Err(error) => trouble.say(format!("could not start the helper: {error}")),
                }
            }
        }

        let wanted = policy::stands_in(scene, shared.trays.load(Ordering::SeqCst));
        if !wanted {
            if let Some(stand_in) = stand_in.take() {
                stand_in.stop().await;
            }
        } else if stand_in.is_none() {
            match StandIn::start(&shared).await {
                Ok(started) => stand_in = started,
                Err(error) => trouble.say(format!("could not serve phones: {error}")),
            }
        }

        tokio::select! {
            () = tokio::time::sleep(LOOK_EVERY) => {}
            () = shared.nudge.0.notified() => {}
            () = stop.notified() => break,
        }
    }

    clients.abort();
    if let Some(stand_in) = stand_in {
        stand_in.stop().await;
    }
    Ok(())
}

/// Says each thing that goes wrong once, not every second for as long as it does.
#[derive(Default)]
struct Trouble(String);

impl Trouble {
    fn say(&mut self, text: String) {
        if self.0 != text {
            warn!("{text}");
            self.0 = text;
        }
    }
}

fn make_pipe(name: &str, access: &Access, first: bool, most: usize) -> io::Result<NamedPipeServer> {
    access.with_attributes(|attributes| {
        // SAFETY: `attributes` points to a valid SECURITY_ATTRIBUTES for the length of this call.
        unsafe {
            ServerOptions::new()
                .first_pipe_instance(first)
                .reject_remote_clients(true)
                .pipe_mode(PipeMode::Byte)
                .max_instances(most)
                .create_with_security_attributes_raw(name, attributes)
        }
    })
}

// ── Tray programs ────────────────────────────────────────────────────────

async fn accept(shared: Arc<Shared>, first: NamedPipeServer) {
    // Ends them all when this ends.
    let mut trays = JoinSet::new();
    let mut waiting = Some(first);
    loop {
        let pipe = match waiting.take() {
            Some(pipe) => pipe,
            // Fails while as many are connected as there may be.
            None => {
                match make_pipe(
                    &shared.config.pipe,
                    &shared.config.access,
                    false,
                    MOST_CLIENTS,
                ) {
                    Ok(pipe) => pipe,
                    Err(_) => {
                        tokio::time::sleep(LOOK_EVERY).await;
                        continue;
                    }
                }
            }
        };
        if pipe.connect().await.is_err() {
            continue;
        }
        // The next one is made before this one is served, so that the name is never without a pipe of ours.
        waiting = make_pipe(
            &shared.config.pipe,
            &shared.config.access,
            false,
            MOST_CLIENTS,
        )
        .ok();
        while trays.try_join_next().is_some() {}
        trays.spawn(serve_tray(Arc::clone(&shared), pipe));
    }
}

/// Counts a tray program for as long as it is connected.
struct Counted(Arc<Shared>);

impl Counted {
    fn new(shared: &Arc<Shared>) -> Self {
        shared.trays.fetch_add(1, Ordering::SeqCst);
        shared.nudge.nudge();
        Self(Arc::clone(shared))
    }
}

impl Drop for Counted {
    fn drop(&mut self) {
        self.0.trays.fetch_sub(1, Ordering::SeqCst);
        self.0.nudge.nudge();
    }
}

async fn serve_tray(shared: Arc<Shared>, mut pipe: NamedPipeServer) {
    // Whatever else it wants, it says hello first.
    let hello = tokio::time::timeout(Duration::from_secs(5), Request::read(&mut pipe)).await;
    let Ok(Ok(Request::Hello(version))) = hello else {
        return;
    };
    let status = Status {
        wire: WIRE_VERSION,
        release: shared.config.release.clone(),
    };
    let Ok(answer) = status.encode() else { return };
    if wire::write(&mut pipe, &answer).await.is_err() {
        return;
    }
    let _counted = Counted::new(&shared);
    info!("a tray program connected");
    if version != WIRE_VERSION {
        warn!("it speaks version {version} and this service {WIRE_VERSION}, so nothing it says is used");
    }

    let mut trouble = Trouble::default();
    loop {
        match Request::read(&mut pipe).await {
            Ok(_) if version != WIRE_VERSION => {}
            Ok(Request::Input(message)) => {
                if let Err(error) = shared.type_message(message) {
                    trouble.say(format!("did not pass on what a phone sent: {error}"));
                }
            }
            Ok(Request::Share(share)) => {
                let phones = share.phones.len();
                let store = shared.config.store.clone();
                // It may have to wait for a file that something else has open.
                match tokio::task::spawn_blocking(move || store.save(&share)).await {
                    Ok(Ok(())) => info!("{phones} phone(s) may use the sign-in screen"),
                    Ok(Err(error)) => warn!("could not keep which phones are paired: {error}"),
                    Err(error) => warn!("could not keep which phones are paired: {error}"),
                }
            }
            Ok(Request::Hello(_)) => {}
            Err(error) => {
                if error.kind() == io::ErrorKind::InvalidData {
                    warn!("closing a tray program's connection: {error}");
                }
                break;
            }
        }
    }
    info!("a tray program disconnected");
}

// ── The helper ───────────────────────────────────────────────────────────

struct RunningHelper {
    session: u32,
    process: Box<dyn Helper>,
    feeding: JoinHandle<()>,
}

impl RunningHelper {
    fn start(shared: &Arc<Shared>, session: u32) -> io::Result<Self> {
        use base64::engine::general_purpose::URL_SAFE_NO_PAD;
        use base64::Engine;
        let name = format!(
            r"\\.\pipe\RemosaSignInHelper-{}",
            URL_SAFE_NO_PAD.encode(remosa_crypto::random_token())
        );
        let pipe = make_pipe(&name, &shared.config.helper_access, true, 1)?;
        let process = shared.machine.start_helper(session, &name)?;
        info!(
            "started a helper (process {}) in session {session}",
            process.id()
        );

        let (to, from) = mpsc::channel(QUEUE);
        *shared.to_helper.lock().unwrap() = Some(to);
        let feeding = tokio::spawn(feed(pipe, process.id(), from));
        Ok(Self {
            session,
            process,
            feeding,
        })
    }

    fn is_running(&self) -> bool {
        self.process.is_running() && !self.feeding.is_finished()
    }
}

impl Drop for RunningHelper {
    fn drop(&mut self) {
        self.feeding.abort();
    }
}

async fn feed(mut pipe: NamedPipeServer, helper: u32, mut from: mpsc::Receiver<ClientMessage>) {
    match tokio::time::timeout(HELPER_PATIENCE, pipe.connect()).await {
        Ok(Ok(())) => {}
        Ok(Err(error)) => return warn!("the helper did not connect: {error}"),
        Err(_) => return warn!("the helper did not connect in time"),
    }
    match pipe::client_process(pipe.as_handle()) {
        Ok(process) if process == helper => {}
        _ => return warn!("something that is not the helper opened its pipe"),
    }
    while let Some(message) = from.recv().await {
        let Ok(frame) = Request::Input(message).encode() else {
            continue;
        };
        if let Err(error) = wire::write(&mut pipe, &frame).await {
            return warn!("the helper stopped listening: {error}");
        }
    }
}

// ── Serving phones while nobody has signed in ────────────────────────────

struct StandIn {
    stop: Arc<Notify>,
    serving: JoinHandle<()>,
}

impl StandIn {
    /// Starts it, unless there is nobody to serve.
    async fn start(shared: &Arc<Shared>) -> Result<Option<Self>, String> {
        let Some(share) = shared.config.store.load() else {
            return Ok(None);
        };
        let mut config = ServerConfig::new(shared.config.store.folder().to_owned());
        config.bind = ([0, 0, 0, 0], share.port).into();
        config.hostname = hostname::get().map_or_else(
            |_| "Desktop-PC".to_owned(),
            |name| name.to_string_lossy().into_owned(),
        );
        // Whoever stands before a locked computer must not be able to add a phone to it.
        config.pairing = PairingMode::Closed;
        config.discovery = shared.config.discovery;

        let input = Messages {
            name: "sign-in screen",
            to: {
                let shared = Arc::clone(shared);
                move |message| shared.type_message(message)
            },
        };
        let no_clipboard = Box::new(|| {
            Err(PlatformError::Os(
                "there is none before somebody signs in".to_owned(),
            ))
        });
        let server = Server::bind(config, Box::new(input), no_clipboard)
            .await
            .map_err(|error| error.to_string())?;
        info!(
            "nobody has signed in: serving {} phone(s) on port {}",
            share.phones.len(),
            share.port
        );
        let stop = Arc::new(Notify::new());
        let stopping = Arc::clone(&stop);
        Ok(Some(Self {
            stop,
            serving: tokio::spawn(server.run(async move { stopping.notified().await })),
        }))
    }

    async fn stop(self) {
        self.stop.notify_one();
        let mut serving = self.serving;
        if tokio::time::timeout(STAND_IN_PATIENCE, &mut serving)
            .await
            .is_err()
        {
            serving.abort();
        }
        info!("no longer serving phones: that is the tray program's again");
    }
}
