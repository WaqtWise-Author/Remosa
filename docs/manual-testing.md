# Manual test plan

The automated tests cover the logic, the network protocol against a stand-in PC, and every screen as a picture. They cannot cover real hardware: radios, the on-screen keyboard, other apps, a real mouse pointer. Run this before a release, with a phone and a PC on the same Wi-Fi. It takes about 20 minutes. Note the phone, Android version and Windows version in the release pull request.

## Setup

1. Install the APK (`./gradlew assembleDebug`, or the release APK) on the phone.
2. On the PC, either install the app the way a person would (the installer: see *Installing and the tray app* below), or build and start the console server with `cargo run --release -p remosa-server -- --verbose`.

## Pairing by QR code

Start with a PC that has never paired (delete its config folder, or use `--key-dir` on an empty one) and an app with no PCs.

- [ ] The PC shows a QR code on its page (tray app) or in the terminal (console server). **Scan QR code** on the phone's *Devices* tab opens the camera (the permission is asked for then, not at start) and a frame to aim at the code.
- [ ] Scanning pairs and connects with no further step: no fingerprint to compare, and the *Devices* list shows the PC as connected.
- [ ] The same code scanned by a second phone is refused (it works once). A new code (**Pair a phone…** or `qr`) works for the second phone.
- [ ] A code older than five minutes is refused, and the app says the PC did not accept the phone and what to do.
- [ ] Deny the camera permission: the scanner says why and has a button for the settings. *Add by address* and the list still work.
- [ ] The `remosa://pair?...` link of a PC that is not paired, sent to the phone as a message and tapped, opens Remosa with *Scan the code instead*; nothing is paired, the PC sees no traffic from the phone, and *Scan the code* opens the scanner.
- [ ] The same link for a PC that is already paired reconnects it with no question.
- [ ] A link opened while connected to a PC does not drop that connection, whether the prompt is closed or the scanner is opened.
- [ ] The console shows the QR code and the address to type, and no link.
- [ ] On a PC with several networks (Wi-Fi plus Tailscale or Docker) the phone still finds the PC, whichever address answers.
- [ ] Console server on a terminal with a white background: the code scans (it is drawn inverted), and `qr light` draws it the other way.
- [ ] A cut-off code (a short terminal window) does not scan; the hint says to make the window taller.

## Pairing and trust

- [ ] First start of the app shows the walkthrough once. *Skip* works, and closing the app and opening it again goes straight to *Devices*.
- [ ] The PC appears under *Nearby* within a few seconds, **once**: a PC that also has Tailscale or Docker networks must not be listed a second time.
- [ ] Tapping it shows a code that equals the *Fingerprint* in the server banner (five groups of four).
- [ ] *They match* connects, and the server prints `paired new device ... Pairing is closed again`.
- [ ] A second phone, or the same app after clearing its data, is refused with "hasn't accepted this phone". After `pair` in the server console, it connects.
- [ ] Restart the server: the phone reconnects by itself (Settings → Connection → *Connect automatically*).
- [ ] Stop the server, delete its `identity.key`, start it again: the app says the PC "has a new identity" and asks for the code again. It does not connect silently.

## Trackpad

- [ ] One finger moves the pointer. Tap clicks. Two quick taps double-click.
- [ ] Tap, then touch and move: drags (select some text).
- [ ] Two-finger scroll, with natural scrolling on and off. Momentum after a flick. The scroll strip works with one finger.
- [ ] Press and hold, and a two-finger tap, right-click. A three-finger tap middle-clicks.
- [ ] *Left* held with one thumb while another finger drags selects text.
- [ ] Settings → Touchpad: speed and acceleration change the feel, and the pad there does not move the real pointer.

## Keyboard

The Keys tab is mostly about how it behaves with the phone's own keyboard, which only a real phone can show.

- [ ] Tap the typing line: the phone's keyboard opens and the line and the key bar stay visible directly above it, not hidden under it.
- [ ] Type a sentence with a deliberate typo (`teh `): the PC receives `the ` and never shows the typo. Swipe-type a word: it arrives when the swipe ends.
- [ ] Menu → *Send each key at once*: every letter appears on the PC as it is pressed, and the phone keyboard's suggestions are gone.
- [ ] An accented letter and an emoji appear on the PC. Holding Backspace on the phone's keyboard deletes repeatedly on the PC.
- [ ] Enter sends the line and the typing line is empty afterwards.
- [ ] Type `ls` without a space and tap *Tab* on the bar: the PC shows `ls` and then the Tab, in that order.
- [ ] Tap *Ctrl*, then `c` on the phone's keyboard: the PC copies, and Ctrl is no longer lit. The same with *Win* then `2` (the second program on the taskbar comes up).
- [ ] Double-tap *Ctrl*: a lock icon shows, several letters give Ctrl+letter, and tapping it again unlocks.
- [ ] Hold *Win* alone for half a second: the Start menu opens.
- [ ] *Fn* shows F1 to F12, Page Up and Down, Insert and Print Screen. Sliding that row presses no key by accident.
- [ ] Holding an arrow key on the bar repeats on the PC. Letting go stops it.
- [ ] The Keyboard page: letters, digits, punctuation, F1 to F12, the editing keys and arrows fit with nothing to scroll sideways. A touch between two keys always presses one of them. Hold *Win* with one finger and tap `2` with another: Win+2. With *Shift* on, the keys show their shifted symbols.
- [ ] Held sideways, the PC keyboard is shown by itself.
- [ ] Leave *Ctrl* on and open the Pad: a *Ctrl + …* pill shows above the pad, and tapping it lets go.
- [ ] Commands page: the shortcuts (Copy, Paste, Undo, Switch app ...) do the right thing.
- [ ] *Choose* adds and removes shortcuts, and they are the same after the app is closed and opened again.
- [ ] *Paste from phone* puts the phone's clipboard text on the PC. *Copy from PC* brings the PC's back.

## Media and actions

- [ ] With a video open in MPC-HC: play/pause, next and previous, *Rewind* and *Forward* (also held), *Full screen* on and off.
- [ ] *Close window* closes MPC-HC, also when another window is in front of it. Without MPC-HC it closes the window in front. With no window open nothing happens; Windows must **not** ask whether to shut down.
- [ ] Media, with MPC-HC in front: *Player volume* changes the volume of the player and not that of Windows; up and down repeat while held, and *Mute* mutes the player.
- [ ] Commands: *PC volume* changes the volume of Windows, and *Mute* mutes it.
- [ ] *Show desktop*, *Task view*, *Screenshot*, *Browser*, *Files* and *Lock screen* each do what their name says.

- [ ] Commands → *Power* (save everything first): *Sleep* and *Hibernate* do it at once, *Restart* and *Shut down* after a question. Each time the Remote says that the PC is asleep or off, and does not go back to connecting while Windows is ending.
- [ ] After each of the four, switch the PC on by hand (after *Restart* it comes back by itself): the phone connects by itself.
- [ ] *Shut down* with an unsaved document open in Notepad or Word: nothing is lost, and the phone connects again if the PC stays on.
- [ ] *Shut down* and *Sleep* with the PC locked.
- [ ] With hibernation off (`powercfg /hibernate off`), *Hibernate* says how to turn it on.

## Staying connected

- [ ] On the Remote, turn the phone's screen off, wait a minute, turn it on: the Remote is still there, says *Reconnecting*, and works again within a few seconds. The same after ten minutes, and after using another app.
- [ ] Close the app and open it again: it connects and goes to the Remote by itself.
- [ ] *Disconnect*, then turn the screen off and on: it stays disconnected. Close the app and open it: it connects.
- [ ] With the PC off, open the app: after some fifteen seconds it says that the PC is asleep or off, and connects by itself once the PC is on.
- [ ] Switch the phone's Wi-Fi off and on: the app shows *Reconnecting* and recovers without help.
- [ ] Stop the server while a key is held down: nothing stays pressed on the PC.
- [ ] Settings → Connection → *Stay connected in the background*: leave the app, and the notification's play, volume and disconnect buttons work. Swiping the app away behaves sensibly.

## Bluetooth

- [ ] *Add device → Bluetooth* walks through pairing the phone with the PC. The pad and the keyboard work.
- [ ] Typing a character the Bluetooth keyboard cannot send shows the notice.

## Looks and accessibility

- [ ] Light, dark and the accent colors. On Android 12 or later, *Colors from your wallpaper*.
- [ ] Font size at its largest and display size at its largest: nothing is cut off or overlapping.
- [ ] Landscape, and a tablet if you have one.
- [ ] The names of the six pages are whole in the bar.
- [ ] While connected, *Devices* shows the PC with *Disconnect*, and another PC can be chosen there.
- [ ] TalkBack: the pad announces its actions, every button has a name, focus order is sensible.
- [ ] System animations turned off: nothing moves.
- [ ] **Settings → About:** the version is right; *Source code and downloads*, *Report a problem* and *Privacy* open the right pages; *Open-source licenses* lists the libraries (scroll it; each has a license) and Back returns to About.
- [ ] *Get Remosa for PC* (Devices, and the first-run walkthrough) opens the project's page on GitHub.

## Installing and the tray app

Do this on Windows 10 and 11 if you can, with the file the release workflow made, not a local build.

- [ ] The installer runs without an administrator prompt; SmartScreen's warning (unsigned build) can be passed with *More info → Run anyway*. Remosa appears in the Start menu with its icon and in *Settings → Apps*. The finished page offers to open it; doing so opens the QR page. The tray icon is the Remosa icon.
- [ ] *Task Manager → Startup apps* lists **Remosa** (not `remosa.exe`) with the publisher, once *Start with Windows* is on. Sign out and in: Remosa is running, in the tray, and **no browser page opened by itself**.
- [ ] Run the installer again while Remosa is running: it updates and Remosa is not left running from the old file. Uninstall: Remosa quits, the Start menu entry and the startup entry go, and the paired phones in `%APPDATA%\Remosa` stay.
- [ ] **All:** the menu's status line follows reality: *Waiting for a phone* with nothing connected, *A phone is connected* while one is, and says so when nothing is paired yet.
- [ ] **All:** the page shows the version beside **Updates**, and **Releases** opens the right page; "This PC" shows where the log file is, that file exists and holds readable lines (and no text you typed while testing the keyboard). Ask for the same log after typing a distinctive sentence from the phone, and look for it in the file: it must not be there.
- [ ] **All:** *Quit* from the menu or the page stops Remosa, and keys a phone was holding are released. `remosa --quit` from a terminal does the same.
- [ ] **All:** the page with the QR code opens from the menu or the icon's left click, counts its five minutes down, shows a new code on a reload, and says when a phone has paired. It does not open from another computer (try the address with this PC's network name instead of `127.0.0.1`: it is refused).
- [ ] *Monochrome tray icon* on: the icon is white on a dark taskbar and black on a light one, and follows within a few seconds when *Settings → Colors* changes. It is sharp at 100 %, 125 % and 150 %.
- [ ] *Tray icon* off: the icon goes at once and stays away after a restart of the PC. Starting Remosa from the Start menu opens the page, where it can be turned on again.

## The sign-in screen

Needs a real PC with a PIN: none of this can be seen by the automatic tests. If something fails, `C:\Program Files\Remosa Sign-in\remosa.log` and `helper\remosa.log` beside it say what the service saw.

- [ ] Installing with *Let my phone type on the Windows sign-in screen* ticked asks for an administrator once. Saying no still leaves Remosa installed and working, and the page then says it is off. The page's **Turn on** and **Turn off** work, each asking once.
- [ ] **Locked** (Win+L), phone connected: move the pointer and press a key on the lock screen's picture; on the page with the PIN, type the PIN from the phone. The PC unlocks and the phone goes on working without reconnecting. Try a password with capitals, digits and symbols too, and with another keyboard language chosen.
- [ ] **After a restart**, with nobody signed in: open the app, connect to the PC, type the PIN. After signing in, the phone reconnects by itself once the tray app is up. The same after a full shutdown and start, and after signing out.
- [ ] After sleep: wake the PC, and type the PIN from the phone.
- [ ] A phone that is not paired is refused at the sign-in screen. A phone that was unpaired (`forget`) is refused there too.
- [ ] While signed in, start something that asks for an administrator: the phone must **not** be able to press *Yes*.
- [ ] Uninstalling removes the service (`Get-Service RemosaSignIn` finds nothing), `C:\Program Files\Remosa Sign-in` and the firewall rule.

## The PC's screen

- [ ] **Remote → Screen**, on the page and in *Full view*: the picture appears within a second, text is sharp once nothing moves, and scrolling a page or moving a window is followed without much delay.
- [ ] Tap, double-tap, press and hold, hold and drag (move a window, select text) and two-finger scroll all happen where the fingers are, also when zoomed in. With display scaling at 125% or 150% too.
- [ ] Two monitors: the button switches between them, and clicks land on the one that is shown.
- [ ] *Type*, and the keyboard button in *Full view*: what is typed appears on the PC, and the place that was tapped last is not hidden behind the phone's keyboard.
- [ ] Lock the PC while watching: the app says so, **Type the PIN** types it (with the sign-in service), and the picture comes back after signing in.
- [ ] Start something that asks for an administrator: the app says the screen cannot be shown, and the picture comes back afterwards.
- [ ] Switch Wi-Fi off and on: it reconnects and the picture goes on. Leave the app: Remosa's processor use on the PC drops to nothing within a few seconds.
- [ ] A second phone is told that another one is watching.
- [ ] An older phone or PC (without this) still works with this one, without the page.

## The PC's files

- [ ] **Remote → Files** shows every drive with something in it, *Desktop* and *Downloads*. A USB stick appears after going to another page and back.
- [ ] Folders come first, "2" before "10", names in Arabic too. Hidden files are not there. A folder with thousands of files (`C:\Windows\System32`) lists to its end.
- [ ] A video opens in the player **in front of the other windows**; so do a picture and a document. One tap opens one window.
- [ ] A file that no program opens, a folder that Windows does not let you into (another account's, in `C:\Users`), and a file that was deleted meanwhile each say what is wrong.
- [ ] The phone's Back goes up a folder, and out of the page from the beginning. A folder is where it was scrolled to.
- [ ] Lock the PC: the page says so. Unlock it, *Try again*: the files are back.

## A PC that sleeps

- [ ] Connect once, put the PC to sleep from its own menu: the Remote says at once that it is asleep or off, and *Devices* says *Off or asleep*. Nothing offers to wake it.
- [ ] Choose the sleeping PC in *Devices*: after a few seconds the app says that it is asleep or off.
- [ ] Wake the PC with its own keyboard while the app is open: the phone connects by itself. With the sign-in service on, the PIN can then be typed.

## Updates

Needs two releases to try for real: install an older one, publish a newer one (**Actions → Release**), then:

- [ ] The tray menu's last-but-two item reads **Check for updates…**; after the check it reads **Update to X…** and the page has the notice with **Install and restart**. Pressing it shows *Downloading…* with a bar, then *Installing…*; Remosa disappears from the tray and comes back by itself, quietly, with no page, as the new version (the page says so). *Start with Windows* is as it was (try it on and off). No administrator prompt, and the download in `%APPDATA%\Remosa\updates\download` is not a problem to leave.
- [ ] **Android, from a downloaded APK:** *Settings → About* shows **Update available** and the Settings tab a dot. *Download and install* first sends you to Android's *Install unknown apps* page for Remosa; allow it, come back, tap again: the progress bar runs, Android asks to confirm (or, on Android 12 and later, may not), and the new version opens. Try with the network off (the message says it cannot reach GitHub).
- [ ] **Android, from F-Droid, Play or Obtainium:** About says which store keeps it up to date and offers no install button.
- [ ] **Desktop:** a release whose `SHA256SUMS` is not signed, or is signed by another key, is announced (the notice says it is not signed and points to the release page) but *Install and restart* is not offered; `remosa --check-update` says the same. (With a development build: `REMOSA_DEV_UPDATE_ORIGIN` for a local fake of GitHub, and `REMOSA_DEV_UPDATE_KEY` for the test key; a release build ignores both.)
- [ ] **All:** a corrupted download is refused: serve a release whose `SHA256SUMS` does not match the file (a development build can be pointed at a local fake of GitHub with `REMOSA_DEV_UPDATE_ORIGIN`); nothing is installed and the message says the checksum did not match.
- [ ] **All:** with *Look for updates every day* switched off, nothing is requested at start (watch the connections with `Get-NetTCPConnection` or a firewall log); **Check now** still works.
- [ ] **All:** `remosa --check-update` prints whether a newer version exists and exits without installing.

## Windows itself

- The firewall prompt appears once. Input does not reach elevated windows unless the server runs as administrator.
