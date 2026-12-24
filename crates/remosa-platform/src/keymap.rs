//! The keyboard modifiers as they arrive from the phone.

/// HID usages (0xE0..=0xE7) for every bit set in a HID modifier bitmap.
///
/// The wire format reuses byte 0 of the HID boot-keyboard report, in which bit
/// *n* is the modifier whose usage is `0xE0 + n` (LCtrl, LShift, LAlt, LGui,
/// RCtrl, RShift, RAlt, RGui).
pub fn modifier_usages(mods: u8) -> impl Iterator<Item = u16> {
    (0..8u16)
        .filter(move |bit| mods & (1 << bit) != 0)
        .map(|bit| 0xE0 + bit)
}

#[cfg(test)]
mod tests {
    use super::*;
    use remosa_protocol::modifiers;

    #[test]
    fn every_modifier_of_the_protocol_is_its_own_hid_usage() {
        let pairs = [
            (modifiers::LCTRL, 0xE0),
            (modifiers::LSHIFT, 0xE1),
            (modifiers::LALT, 0xE2),
            (modifiers::LMETA, 0xE3),
            (modifiers::RCTRL, 0xE4),
            (modifiers::RSHIFT, 0xE5),
            (modifiers::RALT, 0xE6),
            (modifiers::RMETA, 0xE7),
        ];
        for (mask, usage) in pairs {
            assert_eq!(modifier_usages(mask).collect::<Vec<_>>(), [usage]);
        }
    }

    #[test]
    fn a_bitmap_gives_the_usage_of_every_bit_set() {
        assert_eq!(modifier_usages(0).count(), 0);
        assert_eq!(
            modifier_usages(modifiers::LCTRL | modifiers::LSHIFT | modifiers::RALT)
                .collect::<Vec<_>>(),
            [0xE0, 0xE1, 0xE6]
        );
        assert_eq!(modifier_usages(0xFF).count(), 8);
    }
}
