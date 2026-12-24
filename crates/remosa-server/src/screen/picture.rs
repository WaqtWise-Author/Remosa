//! The picture: how it is cut into tiles, which of them changed, and what they are as JPEG.

use jpeg_encoder::{ColorType, Encoder, SamplingFactor};
use remosa_platform::screen::Monitor;

/// The side of a tile. Large enough that a JPEG's fixed tables do not weigh much, small enough that a blinking caret
/// does not send half the screen; a multiple of the 16 pixels that JPEG works in.
pub const TILE: u16 = 192;

/// The widest picture sent, whatever a phone asks for, and the narrowest.
const WIDTHS: std::ops::RangeInclusive<i32> = 320..=2560;

const BYTES: usize = 4;

/// How a monitor becomes a picture.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Layout {
    pub source: (usize, usize),
    pub size: (u16, u16),
}

/// How good a tile looks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Quality {
    /// For what is moving: small, with colours at half the resolution.
    Draft(u8),
    /// For what has come to rest: text is as clear as on the monitor.
    Sharp,
}

const SHARP: u8 = 88;

impl Layout {
    pub fn new(monitor: &Monitor, max_width: u16) -> Self {
        let widest = i32::from(max_width).clamp(*WIDTHS.start(), *WIDTHS.end());
        let width = monitor.width.min(widest).max(1);
        let height = (i64::from(monitor.height) * i64::from(width) + i64::from(monitor.width) / 2)
            / i64::from(monitor.width);
        Self {
            source: (monitor.width as usize, monitor.height as usize),
            size: (width as u16, height.clamp(1, 16_384) as u16),
        }
    }

    fn columns(&self) -> usize {
        usize::from(self.size.0.div_ceil(TILE))
    }

    pub fn tiles(&self) -> usize {
        self.columns() * usize::from(self.size.1.div_ceil(TILE))
    }

    /// Where a tile is on the picture: left, top, width, height.
    pub fn place(&self, tile: usize) -> (usize, usize, usize, usize) {
        let side = usize::from(TILE);
        let (left, top) = (tile % self.columns() * side, tile / self.columns() * side);
        (
            left,
            top,
            side.min(usize::from(self.size.0) - left),
            side.min(usize::from(self.size.1) - top),
        )
    }

    /// The bytes one read of the monitor has.
    pub fn source_bytes(&self) -> usize {
        self.source.0 * self.source.1 * BYTES
    }

    /// The part of the monitor a tile is made of: columns and rows, in pixels.
    fn covers(&self, tile: usize) -> (std::ops::Range<usize>, std::ops::Range<usize>) {
        let (left, top, width, height) = self.place(tile);
        let along = |from: usize, length: usize, source: usize, size: u16| {
            let size = usize::from(size);
            from * source / size..((from + length) * source).div_ceil(size)
        };
        (
            along(left, width, self.source.0, self.size.0),
            along(top, height, self.source.1, self.size.1),
        )
    }

    /// Whether a tile looks different in two reads of the monitor.
    pub fn changed(&self, tile: usize, before: &[u8], now: &[u8]) -> bool {
        let (columns, rows) = self.covers(tile);
        let stride = self.source.0 * BYTES;
        rows.into_iter().any(|row| {
            let line = row * stride + columns.start * BYTES..row * stride + columns.end * BYTES;
            before[line.clone()] != now[line]
        })
    }

    /// A tile as the picture shows it, four bytes a pixel.
    fn render(&self, tile: usize, pixels: &[u8]) -> Vec<u8> {
        let (left, top, width, height) = self.place(tile);
        let stride = self.source.0 * BYTES;
        if self.source.0 == usize::from(self.size.0) {
            return (top..top + height)
                .flat_map(|row| {
                    let start = row * stride + left * BYTES;
                    &pixels[start..start + width * BYTES]
                })
                .copied()
                .collect();
        }

        let columns = shares(left..left + width, self.source.0, usize::from(self.size.0));
        let rows = shares(top..top + height, self.source.1, usize::from(self.size.1));
        let mut out = Vec::with_capacity(width * height * BYTES);
        // Every row of the monitor made as narrow as the picture; two rows of the picture may need the same one.
        let mut narrow: (usize, Vec<u32>) = (usize::MAX, vec![0; width * 3]);
        for (first, weights) in &rows {
            let mut sum = vec![0u32; width * 3];
            for (i, weight) in weights.iter().enumerate() {
                let row = first + i;
                if narrow.0 != row {
                    narrow.0 = row;
                    let line = &pixels[row * stride..(row + 1) * stride];
                    for ((first, weights), out) in columns.iter().zip(narrow.1.chunks_exact_mut(3))
                    {
                        let mut colour = [0u32; 3];
                        let source = line[first * BYTES..].chunks_exact(BYTES);
                        for (weight, pixel) in weights.iter().zip(source) {
                            for (sum, &part) in colour.iter_mut().zip(pixel) {
                                *sum += weight * u32::from(part);
                            }
                        }
                        out.copy_from_slice(&colour.map(|sum| sum >> 4));
                    }
                }
                for (sum, part) in sum.iter_mut().zip(&narrow.1) {
                    *sum += weight * part;
                }
            }
            for colour in sum.chunks_exact(3) {
                let [blue, green, red] =
                    [colour[0], colour[1], colour[2]].map(|sum| ((sum + (1 << 19)) >> 20) as u8);
                out.extend([blue, green, red, 0]);
            }
        }
        out
    }

    /// A tile as JPEG.
    pub fn encode(&self, tile: usize, pixels: &[u8], quality: Quality) -> Vec<u8> {
        let (_, _, width, height) = self.place(tile);
        let picture = self.render(tile, pixels);
        let mut out = Vec::new();
        let (quality, sampling) = match quality {
            Quality::Draft(quality) => (quality, SamplingFactor::F_2_2),
            Quality::Sharp => (SHARP, SamplingFactor::F_1_1),
        };
        let mut encoder = Encoder::new(&mut out, quality);
        encoder.set_sampling_factor(sampling);
        encoder
            .encode(&picture, width as u16, height as u16, ColorType::Bgra)
            .expect("the size is right and writing to memory does not fail");
        out
    }
}

/// For each of `wanted` out of `size` pixels, the first of the `source` pixels it is made of and how much of each,
/// in 4096ths.
fn shares(wanted: std::ops::Range<usize>, source: usize, size: usize) -> Vec<(usize, Vec<u32>)> {
    wanted
        .map(|at| {
            // Measured in `size`ths of a source pixel, everything falls on whole numbers.
            let (from, to) = (at * source, (at + 1) * source);
            let first = from / size;
            let mut weights: Vec<u32> = (first..to.div_ceil(size))
                .map(|pixel| {
                    let covered = to.min((pixel + 1) * size) - from.max(pixel * size);
                    (covered * 4096 / source) as u32
                })
                .collect();
            // What rounding left over, so that white stays white.
            let missing = 4096 - weights.iter().sum::<u32>();
            *weights.iter_mut().max().expect("at least one") += missing;
            (first, weights)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn monitor(width: i32, height: i32) -> Monitor {
        Monitor {
            left: 0,
            top: 0,
            width,
            height,
        }
    }

    fn paint(layout: &Layout, colour: impl Fn(usize, usize) -> [u8; 4]) -> Vec<u8> {
        let (width, height) = layout.source;
        (0..height)
            .flat_map(|y| (0..width).map(move |x| (x, y)))
            .flat_map(|(x, y)| colour(x, y))
            .collect()
    }

    #[test]
    fn a_monitor_is_shown_whole_and_never_larger_than_it_is() {
        for (width, height, asked, size) in [
            (1920, 1080, 1920, (1920, 1080)),
            (1366, 768, 1920, (1366, 768)),
            (3840, 2160, 1920, (1920, 1080)),
            (2560, 1440, 1920, (1920, 1080)),
            (3840, 2160, u16::MAX, (2560, 1440)),
            (1920, 1080, 0, (320, 180)),
            (1080, 1920, 1920, (1080, 1920)),
        ] {
            let layout = Layout::new(&monitor(width, height), asked);
            assert_eq!(layout.size, size, "{width}x{height} for {asked}");
        }
    }

    #[test]
    fn the_tiles_cover_the_picture_once() {
        for (width, height, asked) in [(1920, 1080, 1920), (1366, 768, 1000), (100, 50, 1920)] {
            let layout = Layout::new(&monitor(width, height), asked);
            let (columns, rows) = (usize::from(layout.size.0), usize::from(layout.size.1));
            let mut seen = vec![0u8; columns * rows];
            for tile in 0..layout.tiles() {
                let (left, top, width, height) = layout.place(tile);
                for y in top..top + height {
                    for x in left..left + width {
                        seen[y * columns + x] += 1;
                    }
                }
            }
            assert!(seen.iter().all(|&times| times == 1));
        }
    }

    #[test]
    fn a_changed_pixel_changes_its_tile() {
        for asked in [1920, 1000] {
            let layout = Layout::new(&monitor(1366, 768), asked);
            let before = vec![0u8; layout.source_bytes()];
            for (x, y) in [(0, 0), (1365, 767), (700, 300), (191, 192)] {
                let mut now = before.clone();
                now[(y * 1366 + x) * 4 + 1] = 1;
                let changed: Vec<usize> = (0..layout.tiles())
                    .filter(|&tile| layout.changed(tile, &before, &now))
                    .collect();
                let (size, source) = (layout.size, layout.source);
                let at = (
                    x * usize::from(size.0) / source.0,
                    y * usize::from(size.1) / source.1,
                );
                let there = at.1 / 192 * layout.columns() + at.0 / 192;
                assert!(changed.contains(&there), "{x},{y}: {changed:?}");
                assert!(changed.len() <= 4);
            }
            assert!((0..layout.tiles()).all(|tile| !layout.changed(tile, &before, &before)));
        }
    }

    #[test]
    fn a_smaller_picture_is_an_average_and_keeps_plain_colours_as_they_are() {
        // Two pixels to one: black and white columns make grey.
        let half = Layout::new(&monitor(1280, 8), 640);
        let stripes = paint(&half, |x, _| [if x % 2 == 0 { 0 } else { 254 }; 4]);
        assert!(half
            .render(0, &stripes)
            .chunks(4)
            .all(|pixel| pixel[..3] == [127, 127, 127]));

        for width in [641, 700, 1000, 1366, 1920] {
            let layout = Layout::new(&monitor(width, 300), 640);
            let plain = paint(&layout, |_, _| [255, 128, 1, 0]);
            for tile in 0..layout.tiles() {
                let (_, _, width, height) = layout.place(tile);
                let shown = layout.render(tile, &plain);
                assert_eq!(shown.len(), width * height * 4);
                assert!(shown.chunks(4).all(|pixel| pixel[..3] == [255, 128, 1]));
            }
        }
    }

    #[test]
    fn a_tile_is_a_jpeg_with_the_right_colours_in_the_right_places() {
        let layout = Layout::new(&monitor(400, 300), 1920);
        // Red on the left half, blue on the right (as blue, green, red).
        let pixels = paint(&layout, |x, _| {
            if x < 200 {
                [0, 0, 255, 0]
            } else {
                [255, 0, 0, 0]
            }
        });
        for quality in [Quality::Sharp, Quality::Draft(50)] {
            let jpeg = layout.encode(1, &pixels, quality);
            let mut decoder = jpeg_decoder::Decoder::new(&jpeg[..]);
            let shown = decoder.decode().unwrap();
            let info = decoder.info().unwrap();
            assert_eq!((info.width, info.height), (192, 192));
            let (left, right) = (&shown[..3], &shown[100 * 3..100 * 3 + 3]);
            assert!(left[0] > 240 && left[2] < 15, "{quality:?} {left:?}");
            assert!(right[0] < 15 && right[2] > 240, "{quality:?} {right:?}");
        }
    }
}
