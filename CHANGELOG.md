# Changelog

All notable changes are listed here, newest first. The format follows [Keep a Changelog](https://keepachangelog.com), and the project uses [Semantic Versioning](https://semver.org). The Android app, the desktop app and server and the git tag share one version number.

## [2.7.0] - 2026-12-30

### Changed

- **Android:** the app connects by itself every time it comes to the front, to the PC you used last, and stays on the page you were on: after the screen was off, after another app, and when it is opened (which leads to the Remote). It asks the PC directly, for a few seconds. Before, it only waited to hear the PC, and when it was opened it connected only on the *Devices* page. A PC you disconnected yourself stays disconnected until you choose it or open the app anew. *Settings → Connection → Connect automatically* turns this off.

## [2.6.0] - 2026-12-28

### Added

- **Windows:** *Monochrome tray icon* on the program's page: the icon in white or black, to match the taskbar.
- **Windows:** *Tray icon* on the program's page takes the icon away. Starting Remosa again from the Start menu still opens the page.

### Removed

- Waking a sleeping PC over the network: the *Wake* buttons on the phone, and *Waking this PC* on the program's page. It needs a PC that is connected by cable. The phone still says when the PC sleeps, and connects by itself once it is back.

### Fixed

- **Windows:** *Start with Windows*, *Show a new code* and *Quit Remosa* on the program's page answered "This request did not come from the Remosa page" and did nothing.

## [2.5.0] - 2026-12-25

### Added

- **Android:** *Settings → Gestures* lists what the fingers do on the touchpad.

### Changed

- **Android:** the bar of the Remote's pages has the whole width, with icons that are 30% larger and larger names. The button that stood before it is gone: switching PCs, disconnecting and the delay are on the *Devices* page, and the list of gestures is in Settings.
- **Android:** the volume on the Media page is now that of the player itself, by the keys of MPC-HC (up, down and Ctrl+M). The volume of the whole PC moved to the Commands page.

## [2.4.0] - 2026-12-25

### Added

- **Sleep, Hibernate, Restart and Shut down**, at the end of the Commands page, on Wi-Fi. Restarting and shutting down are asked about first, and never close a program that has something unsaved by force. The phone is told before the PC goes, so it stops calling it and offers **Wake**. If hibernation is off in Windows, the button says how to turn it on.

## [2.3.0] - 2026-12-24

### Added

- **The PC's files on the phone.** On Wi-Fi, the Remote has a **Files** page: the drives, the desktop and the downloads, with the way back shown above and a search by name in the open folder. Tapping a file opens it on the PC with the program Windows opens it with. Files can only be looked at and opened, never changed, and not while the PC is locked.
- **Close window**, on the Media page: closes the video player (MPC-HC, which comes with K-Lite) if it is open, and otherwise the window in front, but never the desktop.
- **Android:** the Media page has *Full screen*, *Rewind* and *Forward*.
- **Windows:** the page of the program can leave the phone's Wake button as the only thing on the network that wakes the PC (**Waking this PC**). It needs an administrator once.

### Changed

- **A new look, on the phone and on the PC**: a cool grey body with raised keys that go down when they are pressed, and orange only for what is on or is the way forward. In dark too.
- **Android:** the Remote has six pages in one bar: Pad, Keyboard, Commands, Media, Files and Screen. The PC's screen is now a page of its own, with the pad under the picture; *Full view* shows it as before.
- **Android:** the Keyboard page is the keyboard of the PC. The ready-made commands (clipboard, shortcuts, and what was under *On the PC*) moved to the Commands page.
- **Only the Wake button wakes a PC.** While a PC sleeps the phone sends it nothing at all: the Remote says that it is asleep and offers **Wake**. The PC tells the phone before it goes to sleep, so there is no trying to reconnect either. When the PC is awake again, the phone connects by itself.

### Fixed

- **Android:** on a phone in Arabic, or another language that reads from right to left, the pages were mirrored, and the PC's keyboard with them.

### Removed

- **Android:** the Slides page, and what is playing on the Media page.

## [2.2.0] - 2026-12-24

### Added

- **Android:** the Keys tab shows the shortcuts you choose (**Choose**, beside the word *Shortcuts*). It starts with the six most used; before, all twelve were always there.

### Changed

- **Android:** the app is orange, like its icon. A phone that still has the old blue changes with the update; any other color you chose stays, and blue is still in *Appearance*.
- **Android:** the touchpad is larger. One slim row stands above it instead of two; the PC's name, the delay and the list of gestures open from the first button in it.
- **Android:** *Devices* and *Settings* begin at the top of the screen, without the empty band above the title.
- **Android:** the two settings pages *Keyboard and clipboard* and *Connection* are one, *Connection and clipboard*.
- **Windows:** updated the libraries behind the tray icon and its event loop (`tray-icon` 0.28, `tao` 0.38, which fixes a freeze while waiting for an event), the network cards (`if-addrs` 0.16) and the connections (`tokio` 1.55).
- Updated the actions that the workflows use.

### Fixed

- **Android:** the **Add device** button lay over the **Pair** button of the last PC in the list. It now comes after the list.

## [2.1.0] - 2026-12-24

### Added

- **The PC's screen on the phone.** On Wi-Fi, the Remote has a **Screen** button that shows what is on the PC and lets you work there: tap to click, press and hold for a right click, hold and move to drag, slide two fingers to scroll, pinch to zoom, and type with the phone's keyboard. With several monitors you can switch between them. Only what changes is sent, encrypted like everything else, and only while a phone is watching; one phone can watch at a time. The page for the PIN and the prompts that ask for an administrator are never shown, since Windows shows them to no program.
- **Waking a sleeping PC.** A paired PC that is off or asleep has a **Wake** button in the phone's list. The phone asks the PC's network card to switch it on (Wake-on-LAN) until the PC answers, and then connects. The PC tells the phone about its network cards each time it is connected, so connect once before the button appears. If the PC does not wake, the app lists what to turn on in it.
- **Typing on the Windows sign-in screen.** A paired phone can now type the PIN or password, both when the PC is locked and right after it starts, before anybody has signed in. Windows takes no input from ordinary programs there, so this is done by a small service that an administrator allows once: the installer offers it, and the page with the QR code turns it on or off (**Windows sign-in screen**). The service types only while the PC is locked or nobody has signed in, never into the prompts that ask for an administrator's permission.

### Changed

- **Beckon is now Remosa, a program of its own.** It has its own name, icon, Android application id (`app.remosa`), installer id, folders, service, UDP port (27631), pairing link (`remosa://`) and discovery messages, so it can be installed next to Beckon and neither gets in the way of the other. Nothing is carried over from Beckon: pair the phone again. What is said below about earlier versions is about Beckon.
- The website, store listings, package manager manifests and public documents are gone: this version is for private use.
- **This version is for Windows PCs and Android phones only.** The Linux and macOS programs, their packages and installers, and the parts of the phone app that adapted to them are gone. The phone app shows the keys and shortcuts of Windows, and no longer asks which system a PC runs.
- The apps look for updates in the GitHub repository whose workflow built them, and trust Remosa's own release key instead of Beckon's.
- **A release is one button** (**Actions → Release → Run workflow**): it builds and tests everything once, signs the checksums with the release key (the repository's secret `REMOSA_RELEASE_KEY`), tags and publishes. The key is therefore kept on GitHub now, so whoever can run workflows in the repository can publish an update.
- CI can be started by hand (**Actions → CI → Run workflow**), and the APK it makes is signed, so that a phone can install it.
- Updated the `tao` library (RUSTSEC-2026-0717).

### Fixed

- **Android:** connecting to a paired PC no longer forgets which system it runs until it says so again.
- **Windows:** pressing Enter on the phone keyboard now presses Enter on the PC. New lines and tabs in typed text were sent as plain characters, which most Windows programs ignore. Reported in #22.

## [2.0.1] - 2026-12-19

A security release. It fixes how the Android app handles a pairing link opened from outside the app, makes updates and the Linux installer check a signature, and updates the libraries that had published advisories. **To update:** open Beckon on the PC and on the phone. Each offers 2.0.1 itself (the tray menu, the page, and **Settings → About** on the phone). Settings and paired phones are kept. What is sent between the phone and the PC has not changed, so a 2.0.0 phone and a 2.0.1 PC work together, whichever you update first.

### Security

- **Desktop updates and `install.sh` now check a signature, not only a checksum.** A release's `SHA256SUMS` is trusted only if it carries a signature by Beckon's release key (`SHA256SUMS.minisig`, made on the owner's computer; the key is not on GitHub). Before, the checksums and the files came from the same release page, so whoever could change one could change the other. A release without a valid signature is announced ("not signed") but never installed by Beckon, and `install.sh` skips or refuses it. The Release workflow now leaves each release as a draft, and `scripts/release.sh` signs it with `scripts/sign-release.sh` and publishes it. **Set up the key before the next release:** `scripts/new-release-key.sh`, then [docs/code-signing.md](docs/code-signing.md#the-release-key). Android is unchanged (Android checks the APK's own signing key).
- **Linux installer:** `install.sh` now needs `minisign` or OpenSSL 3 to check the signature, and refuses a release it cannot check. It installs only signed releases, so it cannot install the releases made before this one.
- **Android:** a `beckon://pair` link opened from outside the app (a message, a web page, another app) no longer pairs a PC. Anyone can send such a link and it could name any address, so for a PC that is not already paired the phone now contacts nothing, changes nothing (the current connection included) and asks you to scan the code inside the app. A link for a PC the phone has already paired still reconnects it. Scanning inside the app is unchanged.
- **Server console:** it no longer prints the pairing link or says to open it on the phone. Use the QR code, or **Add device, Address** in the app, which the console still lists.
- **Libraries:** updated the Rust libraries that the dependency check reported advisories for (13 in all, among them the TLS libraries `rustls` and `rustls-webpki`, and `snow` and `curve25519-dalek` of the encrypted connection, RUSTSEC-2026-0620) and replaced four yanked ones. `snow` now also checks the length of a key when it is set.

## [2.0.0] - 2026-10-18

The first stable release under the name Beckon (formerly Telepad). It brings a new desktop app and server for Windows, Linux and macOS, and a redesigned Android app.

### Renamed Telepad to Beckon

The project is now **Beckon** (formerly Telepad). The apps, packages, files and website use the new name. How it works, including the pairing protocol, has not changed.

#### Upgrade notes

- **Nothing is migrated.** Beckon does not read Telepad's files, settings or pairings. Install Beckon on the phone and on the PC, pair again, and remove Telepad afterwards.
- **Android:** the application id is now `com.omsingh.beckon`, so Beckon installs as a separate app next to Telepad and Telepad does not update to it.
- **Desktop files:** the folder is now `beckon` (`%APPDATA%\Beckon`, `~/Library/Application Support/Beckon`, `~/.config/beckon`) and the log file is `beckon.log`.
- **Names the system sees:** the program is `beckon`, and so are the Linux packages (`beckon`, `beckon-bin` on Arch). The firewall entries are the `Beckon` ufw profile and the `beckon` firewalld service. The udev rule is `60-beckon-uinput.rules`. The start-at-login entry, the `.desktop` file, the macOS bundle id and the LaunchAgent label use the new name too. Remove Telepad's old entries by hand.
- **Environment variables:** `TELEPAD_*` is now `BECKON_*` (`BECKON_FEED`, `BECKON_DOWNLOADS`, `BECKON_REPO`, `BECKON_DEV_UPDATE_ORIGIN`). The old names are no longer read.
- **Pairing links:** QR codes now carry `beckon://pair?...`. Codes made by Telepad do not open in Beckon.
- **Release files** are named `beckon-...`, and the website is <https://beckon.omsingh.me>. The old address redirects to it.

### Upgrading from 1.x

- Install the 2.0 app and the 2.0 desktop app (or server) together.
- The server is a new program, not an update of the old one. It keeps its own files (`identity.key`, `trusted_clients.json`) and does not read the old server's `static.key` or `trusted_clients.bin`. The PC therefore gets a **new identity**: the app will say that the PC *has a new identity*, and you compare the fingerprint once to continue.
- Phones have to be **paired again**, on purpose. The 1.x server accepted every phone that connected, so its list of "paired" phones may include devices you never meant to allow. After installing, start Telepad on the PC and scan its QR code with the app (see *Pairing* in the README).
- The fingerprint is longer: five groups of four characters instead of three. The first three groups are the same as before.

### Desktop app

- **Added** `telepad`, the server as an app for double-clicking: an icon in the tray (the menu bar on a Mac), no window and no console. Its menu shows the state (*A phone is connected*, *Waiting for a phone*), **Pair a phone…**, **Start at login** and **Quit**.
- **Pairing by QR code:** the first start opens a page with a QR code, and **Pair a phone…** shows a new one. Scanning it with the app pairs that phone: the code carries the PC's key (so there is no fingerprint to compare) and a one-time token, good for five minutes and for one phone. The page is served to this computer only, under a secret address, and refuses requests from other sites.
- **Start at login:** a menu choice, and the Windows installer's option. It is a per-user entry (a `Run` value on Windows, a LaunchAgent on macOS, an XDG autostart entry on Linux) and starts Telepad quietly, with no page opening by itself.
- **One copy at a time:** starting Telepad again (from the Start menu, Spotlight or the applications menu) opens the page of the copy that is running instead of failing on the port. `telepad --quit` asks it to quit.
- **Packages:** a Windows installer (per user, no administrator, a Start menu entry and an uninstaller in Settings), a macOS app in a disk image, a Linux tarball with an install script, each with the Telepad icon, plus the console server as before. Windows' list of startup apps and SmartScreen show Telepad's name instead of a bare file name.
- **Linux, in one command:** `curl -fsSL https://telepad-app.vercel.app/install.sh | sh` installs Telepad the way the system likes (a `.deb` with apt, an `.rpm` with dnf or zypper, an Arch package with pacman, or the plain download in your home folder), after checking it against the release's checksums, and `--uninstall` removes it. The packages are also downloads of their own: they put Telepad in the applications menu with its icon and set up the permission it needs to type (`/dev/uinput`), so there is no terminal step. Each is installed, run and removed in a real Debian, Ubuntu, Fedora and Arch before it is published.
- **Added** a build attestation for every release file (check one with `gh attestation verify`), next to `SHA256SUMS`. Signing the Windows and macOS builds is prepared and switches on when the accounts exist: see [docs/code-signing.md](docs/code-signing.md). Until then Windows and macOS warn on first start, and the release notes say how to proceed.
- **Updates, on every device.** Telepad looks for a newer version when it starts and once a day (switchable, in the page's footer and in *Settings → About* on the phone) and offers it; pressing **Install and restart** (or *Download and install* on the phone) downloads it, checks its SHA-256 against the release's `SHA256SUMS`, and installs it the way that copy was installed: the Windows installer runs quietly and keeps *Start at login* as it was, the macOS app swaps itself for the new one, a Linux package is installed through your package manager after the system's own password prompt, a tarball install under `~/.local` swaps its program file, and the phone hands the APK to Android's installer (which also checks the signing key). A copy that Homebrew, an app store or Obtainium looks after is left to it. `telepad --check-update` looks without installing. The apps now say their whole version (`2.0.0-alpha.4`, not only `2.0.0`), the Android `versionCode` goes up with each alpha, and [PRIVACY.md](PRIVACY.md) now describes the one request this makes.
- **Permission to type, asked for in the app:** when the system is not letting Telepad type and click, Telepad starts anyway and says so, instead of stopping. The menu's status line starts with *Needs your permission…*, and the page opens with a notice and a button. On a **Mac** the button opens the Accessibility list (the notice goes away by itself once Telepad is switched on, and comes back if macOS forgets it after an update). On **Linux**, for the tarball (the packages already do this), it is **Allow…**: the system's own password prompt, once, then typing works with no restart. Where there is no prompt, the page lists the commands for a terminal.
- On a desktop without a tray (GNOME without its AppIndicator extension), Telepad opens its page when started instead, which has a **Quit** button.
- **A log file** for the tray app (`telepad.log` in its folder, two megabytes at most, readable by you only): what it did, never what you typed, so that a problem can be reported with something to attach. The page shows its place, the version, and links to updates, *Report a problem*, the privacy statement and the licenses.

### Desktop server

- **Added** a cross-platform server written in Rust: Windows (`SendInput`), Linux (`/dev/uinput`, so Wayland and X11 both work) and macOS (CoreGraphics). It replaces the Windows-only C server.
- **Added** a console for the owner (`pair`, `qr`, `close`, `list`, `forget`, `status`, `help`, `quit`) and options `--port`, `--verbose`, `--key-dir`, `--pair`, `--no-input`, `--insecure-accept-any-client`, and the platform options `--text-via-unicode` (Linux) and `--mac-ctrl-as-cmd` (macOS).
- **Added** pairing by QR code, in the console as well: it prints a QR code (`qr [light]` for a new one) and the `telepad://pair?...` link it holds. The token travels as the payload of the Noise handshake's first message, encrypted to the PC's key, so a phone that has not seen the code cannot use it; a server that does not know about tokens ignores it, and a code is used up by the first phone that pairs with it.
- **Added** a message that tells the phone which operating system the PC runs and what it supports, so the app can show the right key names and shortcuts. Older servers simply do not send it.
- **Security:** a phone must be paired before it can send input. New phones are accepted only while a pairing window is open: the first five minutes of the first run, or after `pair` / `--pair`. The window closes as soon as one phone has paired. A refused phone is told so at once and the console says why. `--insecure-accept-any-client` restores the old accept-everyone behavior for networks you fully control.
- **Security:** fingerprints are 80 bits (they were 48), so a look-alike key cannot be searched for in advance.
- **Fixed:** if the input layer failed while handling a typed text, the error line in the log named the message *with its text*. It names the kind of message only now, and a test keeps it so.
- **Fixed:** keys and mouse buttons a phone was holding are released when it goes silent for 10 seconds, when it is forgotten, and when the server shuts down, instead of staying pressed.
- **Sessions:** a session that has been silent for a minute expires, and the number of sessions is capped; when the cap is reached the least recently active one is dropped first.

### Android app

- **Added** **Scan QR code** (Devices tab): point the camera at the code on the PC and the phone pairs and connects. A `telepad://pair` link opened from anywhere (a message, a camera app) does the same. The scanner explains a denied camera permission and says what is wrong with a code that is expired or damaged.

- **Redesigned** around three places: *Devices*, *Remote* (Pad, Keys, Media) and *Settings*. Material 3, with colors generated from the accent you pick or from your wallpaper (Material You) in light and dark, tested for contrast; portrait, landscape and tablets; TalkBack and reduced-motion support.
- **Added** **Settings → About → Open-source licenses**, a list of every library in the app with its license (made from the app's real dependencies at build time), and a link to the privacy statement. *Get Telepad for PC* now opens the website's download section, which offers the right file for the system.
- **Added** a first-run walkthrough, a pull-to-refresh device list and clear explanations when a connection fails and what to do about it.
- **Touchpad:** a gesture engine with tap, double-tap, tap-and-drag, press-and-hold, two- and three-finger taps, momentum scrolling and a scroll strip; the pad shows what it understood. Mouse buttons that really hold. Four acceleration curves and a pad in the settings to try them on.
- **Keyboard:** type with the phone's own keyboard (swipe typing, autocorrect and voice work; words are sent when the keyboard has finished with them), with the keys a phone keyboard lacks docked right above it: Esc, Tab, Ctrl, Alt, Shift, Win/⌘/Super, the arrows, Home, End and Delete, and F1 to F12, Page Up and Down, Insert and Print Screen on Fn. Tap Ctrl and then a letter on the phone's keyboard for Ctrl+C. Modifiers can be tapped for the next key, double-tapped to lock, or held with one finger while another taps a key, and one that is still on is shown on every tab. A full PC keyboard (what a phone held sideways shows) is a menu choice away, with touch areas that fill the gaps between keys. Shortcuts use the PC's own key names and combinations; clipboard buttons never share anything automatically.
- **Media and remote:** playback and volume with hold-to-repeat, slide controls and PC actions (show desktop, task view, task manager, screenshot, files, browser, lock).
- **Connection:** a PC is identified by its key rather than its address, so a new IP address is still the same PC. The app notices when a PC stops answering, reconnects on its own and says why when it cannot, and warns if a PC answers with a different key than the one you paired. A PC is remembered only after you have confirmed its fingerprint and a secure connection has really worked. Optionally stays connected in the background with a notification that has play/pause, volume and disconnect.
- **Bluetooth:** the keyboard now sends system actions as the PC's own shortcuts, and tells you which characters it cannot type.
- **Changed:** PCs paired with 1.x are carried over, and the favorites list is folded into the device list.
- **Removed** the NDK UDP sender and the old screens.

### Project

- Added a [Code of Conduct](CODE_OF_CONDUCT.md) and a [privacy statement](PRIVACY.md) (Telepad collects nothing), and the issue templates ask for what is needed to look into a problem (versions, the log).
- The desktop programs ship with the licenses of the libraries inside them (`THIRD_PARTY_LICENSES.md`, made from `Cargo.lock` by `scripts/update-licenses.sh`, in the installer, the disk image, the tarball and the console servers' archives); the release stops if it is out of date.
- A dependency check (`cargo deny`: known vulnerabilities, licenses the project can ship, sources) runs for every platform when the dependencies change and every week.
- Manifests for package managers (Arch's AUR, winget, Scoop, Homebrew) and an F-Droid / IzzyOnDroid store listing are prepared in `packaging/` and `android/fastlane/`, with a script that fills them in from a release. The Arch package is tried with `makepkg`; the others are ready to submit. The Linux download includes a udev rule that lets the person at the computer use `/dev/uinput` without a group.

- The release workflow stops unless the tag, the app version and the server version agree, and its test step now runs the debug unit tests (the release variant cannot run the screen tests). It publishes every file under a name with the version and one without it (so `releases/latest/download/telepad-android.apk` keeps working), uses this changelog as the release text, and its `SHA256SUMS` no longer lists itself.
- CI checks formatting (`cargo fmt`), runs Android lint (errors fail the build), builds a minified release APK, and runs hundreds of automated tests, among them networking tests against a stand-in PC that speaks the real protocol, tests of every trust decision, and screen tests that render every screen into the pictures in the README.
- Added `CONTRIBUTING.md`, `SECURITY.md` and this file, issue and pull request templates, Dependabot, a manual test plan for real devices (`docs/manual-testing.md`), and release scripts (`scripts/`).
- Added a landing page (`website/`), the logo and the other brand files (`docs/brand/`).
- Android app versions now follow the project: `versionCode` is derived from `versionName`. (1.0.0 and 1.0.1 both shipped as `versionCode` 1.)

## [1.0.1] and [1.0.0]

The first releases: a Windows server written in C and the first version of the Android app.
