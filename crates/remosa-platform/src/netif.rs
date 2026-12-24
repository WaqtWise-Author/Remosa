//! Enumeration of the machine's usable IPv4 networks, for discovery, and of the network cards that can wake it.

use remosa_protocol::{MacAddress, MAX_WAKE_ADDRESSES};
use std::net::Ipv4Addr;
use windows_sys::Win32::Foundation::{ERROR_BUFFER_OVERFLOW, NO_ERROR};
use windows_sys::Win32::NetworkManagement::IpHelper::{
    GetAdaptersAddresses, GAA_FLAG_INCLUDE_GATEWAYS, GAA_FLAG_SKIP_ANYCAST,
    GAA_FLAG_SKIP_DNS_SERVER, GAA_FLAG_SKIP_MULTICAST, IF_TYPE_ETHERNET_CSMACD, IF_TYPE_IEEE80211,
    IP_ADAPTER_ADDRESSES_LH,
};
use windows_sys::Win32::NetworkManagement::Ndis::IfOperStatusUp;
use windows_sys::Win32::Networking::WinSock::AF_INET;

/// One IPv4 address assigned to a local interface, with its subnet's broadcast
/// address (when it has one).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LocalNetwork {
    pub ip: Ipv4Addr,
    pub prefix_len: u8,
    /// Directed-broadcast address of the subnet. `None` for point-to-point
    /// links and /32 hosts, which have no broadcast domain.
    pub broadcast: Option<Ipv4Addr>,
}

/// Computes the directed-broadcast address of `ip/prefix_len`.
///
/// Returns `None` when the subnet has no broadcast domain (/31 and /32).
pub fn broadcast_address(ip: Ipv4Addr, prefix_len: u8) -> Option<Ipv4Addr> {
    if prefix_len >= 31 {
        return None;
    }
    let mask = u32::MAX
        .checked_shl(32 - u32::from(prefix_len))
        .unwrap_or(0);
    Some(Ipv4Addr::from(u32::from(ip) | !mask))
}

/// Lists every operational, non-loopback, non-link-local IPv4 address on this
/// machine, one entry per distinct address.
///
/// Failure to enumerate (rare) is reported as an empty list: discovery then falls back to the wildcard
/// broadcast/multicast paths instead of aborting the server.
pub fn local_ipv4_networks() -> Vec<LocalNetwork> {
    let interfaces = match if_addrs::get_if_addrs() {
        Ok(list) => list,
        Err(err) => {
            tracing::warn!("could not enumerate network interfaces: {err}");
            return Vec::new();
        }
    };

    let mut networks: Vec<LocalNetwork> = Vec::new();
    for interface in interfaces {
        let if_addrs::IfAddr::V4(v4) = &interface.addr else {
            continue;
        };
        if !interface.is_oper_up() || v4.ip.is_loopback() || v4.ip.is_link_local() {
            continue;
        }
        if v4.ip.is_unspecified() || networks.iter().any(|n| n.ip == v4.ip) {
            continue;
        }
        // Prefer the OS-reported broadcast address, but derive it for
        // platforms/drivers that do not report one on a normal subnet.
        let broadcast = if interface.is_p2p {
            None
        } else {
            v4.broadcast
                .or_else(|| broadcast_address(v4.ip, v4.prefixlen))
        };
        networks.push(LocalNetwork {
            ip: v4.ip,
            prefix_len: v4.prefixlen,
            broadcast,
        });
    }
    networks
}

/// A network card, as far as waking the computer through it goes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Card {
    address: MacAddress,
    wired: bool,
    /// It leads to a router. Virtual cards (Hyper-V, VirtualBox, VMware) mostly lead nowhere.
    has_gateway: bool,
}

/// The network cards a wake-up packet can be addressed to, the likeliest first: the ones in use now, those that lead
/// to a router before those that do not, and cable before Wi-Fi (few computers can be woken over Wi-Fi).
///
/// Failure to list them is an empty list: the phone then just does not offer to wake this computer.
pub fn wake_addresses() -> Vec<MacAddress> {
    choose_cards(cards())
}

fn choose_cards(mut cards: Vec<Card>) -> Vec<MacAddress> {
    if cards.iter().any(|card| card.has_gateway) {
        cards.retain(|card| card.has_gateway);
    }
    cards.sort_by_key(|card| !card.wired);
    let mut chosen: Vec<MacAddress> = Vec::new();
    for card in cards {
        let usable = card.address != [0; 6] && card.address != [0xFF; 6];
        if usable && !chosen.contains(&card.address) && chosen.len() < MAX_WAKE_ADDRESSES {
            chosen.push(card.address);
        }
    }
    chosen
}

/// The Ethernet and Wi-Fi cards that are connected.
fn cards() -> Vec<Card> {
    let flags = GAA_FLAG_INCLUDE_GATEWAYS
        | GAA_FLAG_SKIP_ANYCAST
        | GAA_FLAG_SKIP_MULTICAST
        | GAA_FLAG_SKIP_DNS_SERVER;
    // Windows' advice is to start with 15 KB. The list can grow between two calls, hence more than one try.
    let mut size = 16 * 1024u32;
    for _ in 0..4 {
        // Of u64, because the entries must be aligned to 8 bytes.
        let mut buffer = vec![0u64; (size as usize).div_ceil(size_of::<u64>())];
        let first = buffer.as_mut_ptr().cast::<IP_ADAPTER_ADDRESSES_LH>();
        // SAFETY: the buffer is `size` bytes long, aligned for the entries, and outlives the call.
        let outcome = unsafe {
            GetAdaptersAddresses(
                u32::from(AF_INET),
                flags,
                std::ptr::null(),
                first,
                &mut size,
            )
        };
        match outcome {
            NO_ERROR => {
                let mut found = Vec::new();
                let mut next = first.cast_const();
                // SAFETY: Windows has filled the buffer with a list whose links point into it and end with null.
                while let Some(entry) = unsafe { next.as_ref() } {
                    next = entry.Next;
                    let wired = entry.IfType == IF_TYPE_ETHERNET_CSMACD;
                    if (!wired && entry.IfType != IF_TYPE_IEEE80211)
                        || entry.OperStatus != IfOperStatusUp
                        || entry.PhysicalAddressLength != 6
                    {
                        continue;
                    }
                    let mut address = MacAddress::default();
                    address.copy_from_slice(&entry.PhysicalAddress[..6]);
                    found.push(Card {
                        address,
                        wired,
                        has_gateway: !entry.FirstGatewayAddress.is_null(),
                    });
                }
                return found;
            }
            ERROR_BUFFER_OVERFLOW => {}
            other => {
                tracing::debug!("could not list the network cards: error {other}");
                return Vec::new();
            }
        }
    }
    Vec::new()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(last: u8, wired: bool, has_gateway: bool) -> Card {
        Card {
            address: [2, 0, 0, 0, 0, last],
            wired,
            has_gateway,
        }
    }

    #[test]
    fn the_cards_that_lead_to_a_router_are_the_ones_to_wake_cable_first() {
        let chosen = choose_cards(vec![
            card(1, true, false),
            card(2, false, true),
            card(3, true, true),
        ]);
        assert_eq!(chosen, vec![[2, 0, 0, 0, 0, 3], [2, 0, 0, 0, 0, 2]]);
    }

    #[test]
    fn a_card_without_a_router_is_better_than_none() {
        assert_eq!(
            choose_cards(vec![card(1, true, false)]),
            vec![[2, 0, 0, 0, 0, 1]]
        );
        assert!(choose_cards(Vec::new()).is_empty());
    }

    #[test]
    fn empty_repeated_and_surplus_cards_are_left_out() {
        let mut cards = vec![
            Card {
                address: [0; 6],
                wired: true,
                has_gateway: true,
            },
            Card {
                address: [0xFF; 6],
                wired: true,
                has_gateway: true,
            },
        ];
        cards.extend([1, 1, 2, 3, 4, 5, 6].map(|n| card(n, true, true)));
        let chosen = choose_cards(cards);
        assert_eq!(
            chosen.iter().map(|a| a[5]).collect::<Vec<_>>(),
            vec![1, 2, 3, 4]
        );
    }

    #[test]
    fn this_computers_cards_can_be_listed() {
        // Which there are depends on where the tests run.
        let chosen = wake_addresses();
        assert!(chosen.len() <= MAX_WAKE_ADDRESSES);
        assert!(chosen.iter().all(|a| *a != [0; 6]), "{chosen:?}");
    }

    fn ip(s: &str) -> Ipv4Addr {
        s.parse().unwrap()
    }

    #[test]
    fn broadcast_for_common_prefixes() {
        assert_eq!(
            broadcast_address(ip("192.168.1.42"), 24),
            Some(ip("192.168.1.255"))
        );
        assert_eq!(
            broadcast_address(ip("10.95.31.7"), 24),
            Some(ip("10.95.31.255"))
        );
        assert_eq!(
            broadcast_address(ip("172.16.5.9"), 12),
            Some(ip("172.31.255.255"))
        );
        assert_eq!(
            broadcast_address(ip("192.168.1.130"), 25),
            Some(ip("192.168.1.255"))
        );
        assert_eq!(
            broadcast_address(ip("192.168.1.10"), 26),
            Some(ip("192.168.1.63"))
        );
        assert_eq!(
            broadcast_address(ip("10.1.2.3"), 8),
            Some(ip("10.255.255.255"))
        );
    }

    #[test]
    fn broadcast_for_extreme_prefixes() {
        // /0 covers the whole address space.
        assert_eq!(
            broadcast_address(ip("10.0.0.1"), 0),
            Some(ip("255.255.255.255"))
        );
        assert_eq!(
            broadcast_address(ip("10.0.0.1"), 1),
            Some(ip("127.255.255.255"))
        );
        // /31 (point-to-point) and /32 (host route) have no broadcast domain.
        assert_eq!(broadcast_address(ip("10.0.0.1"), 31), None);
        assert_eq!(broadcast_address(ip("10.0.0.1"), 32), None);
    }

    #[test]
    fn enumeration_returns_only_usable_unique_addresses() {
        let networks = local_ipv4_networks();
        for (i, n) in networks.iter().enumerate() {
            assert!(!n.ip.is_loopback(), "{n:?}");
            assert!(!n.ip.is_link_local(), "{n:?}");
            assert!(!n.ip.is_unspecified(), "{n:?}");
            assert!(n.prefix_len <= 32, "{n:?}");
            if let Some(b) = n.broadcast {
                // The broadcast address must live in the same subnet as the host.
                let mask = u32::MAX
                    .checked_shl(32 - u32::from(n.prefix_len))
                    .unwrap_or(0);
                assert_eq!(u32::from(b) & mask, u32::from(n.ip) & mask, "{n:?}");
            }
            assert!(
                networks[i + 1..].iter().all(|o| o.ip != n.ip),
                "duplicate {n:?}"
            );
        }
    }
}
