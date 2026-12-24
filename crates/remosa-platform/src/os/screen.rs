//! The monitors, and what they show, through GDI. It is not the fastest way there is, but it works on every
//! graphics card, over a remote desktop and in a virtual machine.

use super::desktop::{self, Reach};
use crate::backend::{PlatformError, Result};
use crate::screen::{Monitor, ScreenSource};
use std::ptr::null_mut;
use windows_sys::core::BOOL;
use windows_sys::Win32::Foundation::{GetLastError, LPARAM, POINT, RECT, TRUE};
use windows_sys::Win32::Graphics::Gdi::*;
use windows_sys::Win32::UI::HiDpi::{
    SetThreadDpiAwarenessContext, DPI_AWARENESS_CONTEXT, DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    GetCursorInfo, GetSystemMetrics, CURSORINFO, CURSOR_SHOWING, MONITORINFOF_PRIMARY,
    SM_CXVIRTUALSCREEN, SM_CYVIRTUALSCREEN, SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN,
};

/// While this lives, Windows talks to the thread in real pixels, however much each monitor is magnified.
struct RealPixels(DPI_AWARENESS_CONTEXT);

impl RealPixels {
    fn new() -> Self {
        // SAFETY: takes one of the values Windows defines, and changes only the calling thread.
        Self(unsafe { SetThreadDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2) })
    }
}

impl Drop for RealPixels {
    fn drop(&mut self) {
        if !self.0.is_null() {
            // SAFETY: what the thread had before.
            unsafe { SetThreadDpiAwarenessContext(self.0) };
        }
    }
}

fn list_monitors() -> Vec<Monitor> {
    unsafe extern "system" fn add(monitor: HMONITOR, _: HDC, _: *mut RECT, list: LPARAM) -> BOOL {
        let mut info = MONITORINFO {
            cbSize: size_of::<MONITORINFO>() as u32,
            // SAFETY: plain numbers, for which zero is a value.
            ..unsafe { std::mem::zeroed() }
        };
        // SAFETY: `info` says its size, and `list` is the vector below, which outlives the call.
        unsafe {
            if GetMonitorInfoW(monitor, &mut info) != 0 {
                let list = &mut *(list as *mut Vec<(bool, Monitor)>);
                let RECT {
                    left,
                    top,
                    right,
                    bottom,
                } = info.rcMonitor;
                let found = Monitor {
                    left,
                    top,
                    width: right - left,
                    height: bottom - top,
                };
                if found.width > 0 && found.height > 0 {
                    list.push((info.dwFlags & MONITORINFOF_PRIMARY != 0, found));
                }
            }
        }
        TRUE
    }
    let mut found: Vec<(bool, Monitor)> = Vec::new();
    // SAFETY: the callback only uses the vector, during this call.
    unsafe {
        EnumDisplayMonitors(
            null_mut(),
            std::ptr::null(),
            Some(add),
            &raw mut found as LPARAM,
        );
    }
    found.sort_by_key(|(main, monitor)| (!main, monitor.left, monitor.top));
    found.into_iter().map(|(_, monitor)| monitor).collect()
}

/// Where `SendInput` wants an absolute movement to go so that the pointer lands on a point of a monitor.
pub(super) fn pointer_target(monitor: u8, x: u16, y: u16) -> Result<(i32, i32)> {
    let _real = RealPixels::new();
    let monitor = *list_monitors()
        .get(usize::from(monitor))
        .ok_or_else(|| PlatformError::Os("that monitor is not there any more".to_owned()))?;
    let (x, y) = monitor.pixel(x, y);
    // SAFETY: only reads numbers.
    let metric = |index| unsafe { GetSystemMetrics(index) };
    Ok((
        absolute(x - metric(SM_XVIRTUALSCREEN), metric(SM_CXVIRTUALSCREEN)),
        absolute(y - metric(SM_YVIRTUALSCREEN), metric(SM_CYVIRTUALSCREEN)),
    ))
}

/// The middle of a pixel, in 65536ths of a desktop of this size.
fn absolute(pixel: i32, size: i32) -> i32 {
    let size = i64::from(size.max(1));
    ((i64::from(pixel) * 2 + 1) * 65_536 / (size * 2)).clamp(0, 65_535) as i32
}

/// A picture in memory that Windows can draw into.
struct Canvas {
    dc: HDC,
    bitmap: HBITMAP,
    before: HGDIOBJ,
    bits: *const u8,
    width: i32,
    height: i32,
}

impl Canvas {
    fn new(like: HDC, width: i32, height: i32) -> Result<Self> {
        let info = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: width,
                // Negative: rows from the top.
                biHeight: -height,
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB,
                biSizeImage: 0,
                biXPelsPerMeter: 0,
                biYPelsPerMeter: 0,
                biClrUsed: 0,
                biClrImportant: 0,
            },
            bmiColors: [RGBQUAD {
                rgbBlue: 0,
                rgbGreen: 0,
                rgbRed: 0,
                rgbReserved: 0,
            }],
        };
        let mut bits = null_mut();
        // SAFETY: valid arguments. What was made is let go of if the rest fails, and by `drop` if it does not.
        unsafe {
            let dc = CreateCompatibleDC(like);
            if dc.is_null() {
                return Err(failed("CreateCompatibleDC"));
            }
            let bitmap = CreateDIBSection(dc, &info, DIB_RGB_COLORS, &mut bits, null_mut(), 0);
            if bitmap.is_null() || bits.is_null() {
                let error = failed("CreateDIBSection");
                DeleteDC(dc);
                return Err(error);
            }
            Ok(Self {
                dc,
                bitmap,
                before: SelectObject(dc, bitmap),
                bits: bits.cast(),
                width,
                height,
            })
        }
    }

    fn pixels(&self) -> &[u8] {
        // SAFETY: the section is this large (32 bits a pixel leave no gap between rows), it lives as long as the
        // bitmap, and `GdiFlush` was called since Windows last drew into it.
        unsafe {
            std::slice::from_raw_parts(self.bits, self.width as usize * self.height as usize * 4)
        }
    }
}

impl Drop for Canvas {
    fn drop(&mut self) {
        // SAFETY: made in `new`, and let go of once. A bitmap goes after it has left its context.
        unsafe {
            SelectObject(self.dc, self.before);
            DeleteObject(self.bitmap);
            DeleteDC(self.dc);
        }
    }
}

fn failed(what: &str) -> PlatformError {
    // SAFETY: reads the calling thread's last error.
    let error = unsafe { GetLastError() };
    PlatformError::Os(format!(
        "the screen could not be read: {what} (error {error})"
    ))
}

pub struct Gdi {
    canvas: Option<Canvas>,
}

impl Gdi {
    pub fn new() -> Self {
        Self { canvas: None }
    }
}

impl ScreenSource for Gdi {
    fn monitors(&mut self) -> Vec<Monitor> {
        let _real = RealPixels::new();
        list_monitors()
    }

    fn read(&mut self, monitor: Monitor, pixels: &mut Vec<u8>) -> Result<()> {
        let _real = RealPixels::new();
        desktop::attach(Reach::MyDesktop)?;
        // SAFETY: valid arguments, and the screen's context is given back.
        unsafe {
            let screen = GetDC(null_mut());
            if screen.is_null() {
                return Err(failed("GetDC"));
            }
            let copied = (|| {
                let fits = |canvas: &Canvas| {
                    (canvas.width, canvas.height) == (monitor.width, monitor.height)
                };
                if !self.canvas.as_ref().is_some_and(fits) {
                    self.canvas = None;
                    self.canvas = Some(Canvas::new(screen, monitor.width, monitor.height)?);
                }
                let canvas = self.canvas.as_ref().expect("made just now");
                let ok = BitBlt(
                    canvas.dc,
                    0,
                    0,
                    monitor.width,
                    monitor.height,
                    screen,
                    monitor.left,
                    monitor.top,
                    SRCCOPY,
                );
                if ok == 0 {
                    return Err(failed("BitBlt"));
                }
                GdiFlush();
                pixels.clear();
                pixels.extend_from_slice(canvas.pixels());
                Ok(())
            })();
            ReleaseDC(null_mut(), screen);
            copied
        }
    }

    fn cursor(&mut self) -> Option<(i32, i32)> {
        let _real = RealPixels::new();
        let mut info = CURSORINFO {
            cbSize: size_of::<CURSORINFO>() as u32,
            flags: 0,
            hCursor: null_mut(),
            ptScreenPos: POINT { x: 0, y: 0 },
        };
        // SAFETY: `info` says its size.
        let ok = unsafe { GetCursorInfo(&mut info) };
        (ok != 0 && info.flags & CURSOR_SHOWING != 0)
            .then_some((info.ptScreenPos.x, info.ptScreenPos.y))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_pixel_said_to_windows_is_the_one_meant() {
        for size in [2, 800, 1366, 1920, 3840, 5760, 7680] {
            for pixel in [0, 1, size / 3, size / 2, size - 1] {
                let sent = i64::from(absolute(pixel, size));
                // What Windows makes of it.
                assert_eq!(sent * i64::from(size) / 65_536, i64::from(pixel), "{size}");
            }
        }
    }

    #[test]
    fn a_monitor_that_is_not_there_is_not_pointed_at() {
        assert!(pointer_target(200, 0, 0).is_err());
    }
}
