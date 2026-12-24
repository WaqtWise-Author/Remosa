//! What the computer's monitors show.

use crate::backend::Result;

/// A monitor's place on the desktop, in its own pixels.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Monitor {
    pub left: i32,
    pub top: i32,
    pub width: i32,
    pub height: i32,
}

impl Monitor {
    /// The pixel at a point given in 65536ths of the monitor.
    pub fn pixel(&self, x: u16, y: u16) -> (i32, i32) {
        let along = |size: i32, part: u16| ((i64::from(size) * i64::from(part)) >> 16) as i32;
        (
            self.left + along(self.width, x),
            self.top + along(self.height, y),
        )
    }

    /// The other way round: where a pixel is, in 65536ths, or `None` if it is on another monitor.
    pub fn part(&self, (x, y): (i32, i32)) -> Option<(u16, u16)> {
        let along = |size: i32, at: i32| {
            (0..size)
                .contains(&at)
                .then(|| ((i64::from(at) * 65_536 + 32_768) / i64::from(size)) as u16)
        };
        Some((
            along(self.width, x - self.left)?,
            along(self.height, y - self.top)?,
        ))
    }
}

/// Reads the monitors. Used from the thread that made it.
pub trait ScreenSource {
    /// The monitors there are now: the main one, then the others from left to right.
    fn monitors(&mut self) -> Vec<Monitor>;

    /// Reads all of `monitor` into `pixels`: rows from the top, four bytes a pixel (blue, green, red, nothing).
    /// Fails with [`PlatformError::SecureDesktop`](crate::PlatformError::SecureDesktop) while Windows shows what
    /// programs may not see.
    fn read(&mut self, monitor: Monitor, pixels: &mut Vec<u8>) -> Result<()>;

    /// Where the pointer is on the desktop, unless it is hidden.
    fn cursor(&mut self) -> Option<(i32, i32)>;
}

/// Reads the monitors of this computer.
pub fn open_screen() -> Box<dyn ScreenSource> {
    Box::new(crate::os::screen::Gdi::new())
}

#[cfg(test)]
mod tests {
    use super::*;

    const SECOND: Monitor = Monitor {
        left: -1280,
        top: 40,
        width: 1280,
        height: 1024,
    };

    #[test]
    fn a_point_on_the_picture_is_a_pixel_of_the_monitor() {
        assert_eq!(SECOND.pixel(0, 0), (-1280, 40));
        assert_eq!(SECOND.pixel(u16::MAX, u16::MAX), (-1, 40 + 1023));
        assert_eq!(SECOND.pixel(1 << 15, 1 << 15), (-640, 40 + 512));
    }

    #[test]
    fn a_pixel_said_in_parts_comes_back_as_itself() {
        for monitor in [
            SECOND,
            Monitor {
                left: 0,
                top: 0,
                width: 3840,
                height: 2160,
            },
        ] {
            for i in 0..monitor.height {
                let at = (monitor.left + i, monitor.top + i);
                let (x, y) = monitor.part(at).unwrap();
                assert_eq!(monitor.pixel(x, y), at);
            }
            assert_eq!(monitor.part((monitor.left - 1, monitor.top)), None);
            assert_eq!(
                monitor.part((monitor.left, monitor.top + monitor.height)),
                None
            );
        }
    }

    #[test]
    fn the_real_screen_can_be_read() {
        let mut screen = open_screen();
        // There may be no desktop where this runs.
        for monitor in screen.monitors() {
            let mut pixels = Vec::new();
            for _ in 0..2 {
                let start = std::time::Instant::now();
                let read = screen.read(monitor, &mut pixels);
                println!("{monitor:?}: {read:?} in {:?}", start.elapsed());
                if read.is_ok() {
                    assert_eq!(pixels.len() as i32, monitor.width * monitor.height * 4);
                }
            }
        }
        screen.cursor();
    }
}
