//! The Windows tray: an icon with a menu, served by an event loop on the main thread.
//!
//! Windows insists on the loop (it delivers the icon's clicks as window messages), so this takes over the calling
//! thread and ends the program when stopped.

use super::{Command, Commands, Handle, Menu};
use crate::icon;
use std::sync::Arc;
use tao::event::{Event, StartCause};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tray_icon::menu::{CheckMenuItem, Menu as NativeMenu, MenuEvent, MenuItem, PredefinedMenuItem};
use tray_icon::{Icon, MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};

/// What reaches the loop from outside it.
enum Wake {
    /// A choice in the menu.
    Menu(MenuEvent),
    /// A click on the icon itself.
    Click(TrayIconEvent),
    /// New words for the menu.
    Update(Menu),
    /// Time to end.
    Stop,
}

pub fn run(
    menu: Menu,
    commands: Commands,
    ready: impl FnOnce(Handle) + Send + 'static,
    unavailable: impl FnOnce(String) + Send + 'static,
) {
    let event_loop = EventLoopBuilder::<Wake>::with_user_event().build();
    // The tray's own events arrive on other threads; each wakes the loop.
    let proxy = event_loop.create_proxy();
    MenuEvent::set_event_handler(Some(Arc::new(move |event| {
        let _ = proxy.send_event(Wake::Menu(event));
    })));
    let proxy = event_loop.create_proxy();
    TrayIconEvent::set_event_handler(Some(move |event| {
        let _ = proxy.send_event(Wake::Click(event));
    }));

    let for_update = event_loop.create_proxy();
    let for_stop = event_loop.create_proxy();
    let handle = Handle::new(
        move |menu| {
            let _ = for_update.send_event(Wake::Update(menu));
        },
        move || {
            let _ = for_stop.send_event(Wake::Stop);
        },
    );

    let pair = MenuItem::new("Pair a phone…", true, None);
    let update = MenuItem::new(&menu.update, true, None);
    let native = NativeMenu::new();
    let autostart = CheckMenuItem::new("Start with Windows", true, menu.autostart, None);
    let quit = MenuItem::new("Quit Remosa", true, None);
    let status = MenuItem::new(&menu.status, false, None);

    let mut tray: Option<TrayIcon> = None;
    let mut ready = Some(ready);
    let mut unavailable = Some(unavailable);
    let mut handle = Some(handle);
    let mut menu = menu;

    event_loop.run(move |event, _, control_flow| {
        *control_flow = ControlFlow::Wait;
        match event {
            // The icon is made once the loop is running, which is what serves it.
            Event::NewEvents(StartCause::Init) => {
                match build(&menu, &native, &status, &pair, &update, &autostart, &quit) {
                    Ok(built) => {
                        tray = Some(built);
                    }
                    Err(reason) => {
                        if let Some(unavailable) = unavailable.take() {
                            unavailable(reason);
                        }
                    }
                }
                if let (Some(ready), Some(handle)) = (ready.take(), handle.take()) {
                    ready(handle);
                }
            }
            Event::UserEvent(Wake::Menu(event)) => {
                if event.id == *pair.id() {
                    commands(Command::Pair);
                } else if event.id == *update.id() {
                    commands(Command::Update);
                } else if event.id == *autostart.id() {
                    commands(Command::ToggleAutostart);
                } else if event.id == *quit.id() {
                    commands(Command::Quit);
                }
            }
            Event::UserEvent(Wake::Click(TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            })) => commands(Command::Pair),
            Event::UserEvent(Wake::Update(new)) => {
                if new != menu {
                    status.set_text(&new.status);
                    autostart.set_checked(new.autostart);
                    update.set_text(&new.update);
                    if let Some(tray) = &tray {
                        let _ = tray.set_tooltip(Some(format!("Remosa: {}", new.status)));
                    }
                    menu = new;
                }
            }
            Event::UserEvent(Wake::Stop) => {
                // The icon must be taken away, or Windows leaves a dead one in the tray until it is hovered.
                tray.take();
                *control_flow = ControlFlow::Exit;
            }
            _ => {}
        }
    });
}

/// Makes the icon with its menu.
fn build(
    menu: &Menu,
    native: &NativeMenu,
    status: &MenuItem,
    pair: &MenuItem,
    update: &MenuItem,
    autostart: &CheckMenuItem,
    quit: &MenuItem,
) -> Result<TrayIcon, String> {
    native
        .append_items(&[
            status,
            &PredefinedMenuItem::separator(),
            pair,
            update,
            autostart,
            &PredefinedMenuItem::separator(),
            quit,
        ])
        .map_err(|error| error.to_string())?;

    let image = Icon::from_rgba(icon::APP.rgba.to_vec(), icon::APP.size, icon::APP.size)
        .map_err(|error| error.to_string())?;

    TrayIconBuilder::new()
        .with_menu(Box::new(native.clone()))
        // A click on the icon shows the code; the menu is for the right button.
        .with_menu_on_left_click(false)
        .with_tooltip(format!("Remosa: {}", menu.status))
        .with_icon(image)
        .build()
        .map_err(|error| error.to_string())
}
