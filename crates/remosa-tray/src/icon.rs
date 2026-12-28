//! The tray icon, as raw RGBA bytes drawn from the brand icon (`assets/make-icons.sh` makes them).

/// A square icon.
pub struct Icon {
    pub rgba: Vec<u8>,
    pub size: u32,
}

/// What the icon looks like.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Style {
    /// The app icon.
    Colour,
    /// One colour, for a dark taskbar.
    White,
    /// One colour, for a light taskbar.
    Black,
}

const APP: (u32, &[u8]) = (64, include_bytes!("../assets/icon-64.rgba"));

/// The icon in one colour, smallest first: how much of each pixel is covered. So small a drawing blurs when it is
/// scaled, hence one for each size that Windows uses (100 % to 400 %).
const GLYPHS: [(u32, &[u8]); 8] = [
    (16, include_bytes!("../assets/tray-16.alpha")),
    (20, include_bytes!("../assets/tray-20.alpha")),
    (24, include_bytes!("../assets/tray-24.alpha")),
    (28, include_bytes!("../assets/tray-28.alpha")),
    (32, include_bytes!("../assets/tray-32.alpha")),
    (40, include_bytes!("../assets/tray-40.alpha")),
    (48, include_bytes!("../assets/tray-48.alpha")),
    (64, include_bytes!("../assets/tray-64.alpha")),
];

/// The icon to show where Windows shows it at `wanted` pixels.
pub fn draw(style: Style, wanted: u32) -> Icon {
    let shade = match style {
        Style::Colour => {
            let (size, rgba) = APP;
            return Icon {
                rgba: rgba.to_vec(),
                size,
            };
        }
        Style::White => 0xFF,
        // The black of Windows' own icons.
        Style::Black => 0x1A,
    };
    let (size, covered) = GLYPHS
        .into_iter()
        .find(|(size, _)| *size >= wanted)
        .unwrap_or(GLYPHS[GLYPHS.len() - 1]);
    Icon {
        rgba: covered
            .iter()
            .flat_map(|alpha| [shade, shade, shade, *alpha])
            .collect(),
        size,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const STYLES: [Style; 3] = [Style::Colour, Style::White, Style::Black];

    #[test]
    fn an_icon_is_exactly_the_size_it_says_and_draws_something() {
        for style in STYLES {
            for wanted in [16, 20, 24, 28, 32, 40, 48, 64] {
                let icon = draw(style, wanted);
                let pixels = (icon.size * icon.size) as usize;
                assert_eq!(icon.rgba.len(), pixels * 4, "{style:?} {wanted}");
                let covered = icon.rgba.iter().skip(3).step_by(4).filter(|a| **a > 0);
                assert!(covered.count() > pixels / 10, "{style:?} {wanted}");
            }
        }
    }

    #[test]
    fn one_colour_is_one_colour_and_leaves_the_taskbar_to_be_seen() {
        for (style, shade) in [(Style::White, 0xFF), (Style::Black, 0x1A)] {
            let icon = draw(style, 24);
            for pixel in icon.rgba.as_chunks::<4>().0 {
                assert_eq!(pixel[..3], [shade; 3]);
            }
            assert_eq!(icon.rgba[3], 0, "the corner is empty");
        }
    }

    #[test]
    fn the_drawing_is_the_one_made_for_the_size_or_the_next_larger() {
        let size = |wanted| draw(Style::White, wanted).size;
        assert_eq!([16, 24, 28].map(size), [16, 24, 28]);
        assert_eq!([1, 18, 36].map(size), [16, 20, 40]);
        assert_eq!(size(256), 64);
    }
}
