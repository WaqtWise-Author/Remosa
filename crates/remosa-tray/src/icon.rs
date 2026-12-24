//! The tray icon, as raw RGBA bytes drawn from the brand icon (`assets/make-icons.sh` makes them).

/// A square icon.
#[derive(Clone, Copy)]
pub struct Icon {
    pub rgba: &'static [u8],
    pub size: u32,
}

/// The app icon.
pub const APP: Icon = Icon {
    rgba: include_bytes!("../assets/icon-64.rgba"),
    size: 64,
};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_icon_is_exactly_the_size_it_says() {
        assert_eq!(APP.rgba.len(), (APP.size * APP.size * 4) as usize);
    }

    #[test]
    fn the_icon_draws_something() {
        let visible = APP
            .rgba
            .as_chunks::<4>()
            .0
            .iter()
            .filter(|pixel| pixel[3] > 0)
            .count();
        let pixels = (APP.size * APP.size) as usize;
        assert!(visible > pixels / 10, "an icon that is nearly empty");
    }
}
