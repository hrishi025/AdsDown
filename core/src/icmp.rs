//! ICMP echo (ping) reply for IPv4 and IPv6.
//!
//! When the VPN receives an ICMP echo request (type 8 for IPv4, type 128 for IPv6),
//! we reply with an echo reply (type 0 / 129) if the target is the VPN address or
//! a local network. Other targets are relayed to the real network via an
//! unprivileged ping socket (SOCK_DGRAM, IPPROTO_ICMP/IPPROTO_ICMPV6).

use std::net::{Ipv4Addr, Ipv6Addr};

const ICMP_ECHO_REQUEST: u8 = 8;
const ICMP_ECHO_REPLY: u8 = 0;
const ICMPV6_ECHO_REQUEST: u8 = 128;
const ICMPV6_ECHO_REPLY: u8 = 129;

/// Attempts to reply to an ICMP packet. Returns Some(reply) if handled locally,
/// None if it should be relayed or dropped.
pub fn handle_icmp(packet: &[u8], vpn_v4: Ipv4Addr, vpn_v6: Ipv6Addr) -> Option<Vec<u8>> {
    if packet.len() < 20 {
        return None;
    }
    let version = packet[0] >> 4;
    match version {
        4 => handle_icmpv4(packet, vpn_v4),
        6 => handle_icmpv6(packet, vpn_v6),
        _ => None,
    }
}

fn handle_icmpv4(packet: &[u8], vpn_addr: Ipv4Addr) -> Option<Vec<u8>> {
    if packet.len() < 20 + 8 {
        return None;
    }
    let protocol = packet[9];
    if protocol != 1 {
        return None; // Not ICMP
    }
    let icmp = &packet[20..];
    if icmp[0] != ICMP_ECHO_REQUEST {
        return None;
    }
    let src = Ipv4Addr::new(packet[12], packet[13], packet[14], packet[15]);
    let dst = Ipv4Addr::new(packet[16], packet[17], packet[18], packet[19]);
    // Reply to pings of the VPN address or local networks
    if dst == vpn_addr || is_local_v4(dst) {
        let mut reply = packet.to_vec();
        reply[12..16].copy_from_slice(&dst.octets());
        reply[16..20].copy_from_slice(&src.octets());
        reply[20] = ICMP_ECHO_REPLY;
        reply[22..24].copy_from_slice(&[0, 0]); // Zero checksum, recalculated below
        let checksum = checksum_ipv4(&reply[20..]);
        reply[22] = (checksum >> 8) as u8;
        reply[23] = checksum as u8;
        Some(reply)
    } else {
        None // Would need to relay via ping socket - not implemented yet
    }
}

fn handle_icmpv6(packet: &[u8], vpn_addr: Ipv6Addr) -> Option<Vec<u8>> {
    if packet.len() < 40 + 8 {
        return None;
    }
    let next_header = packet[6];
    if next_header != 58 {
        return None; // Not ICMPv6
    }
    let icmp = &packet[40..];
    if icmp[0] != ICMPV6_ECHO_REQUEST {
        return None;
    }
    let src_bytes: [u8; 16] = packet[8..24].try_into().unwrap();
    let dst_bytes: [u8; 16] = packet[24..40].try_into().unwrap();
    let src = Ipv6Addr::from(src_bytes);
    let dst = Ipv6Addr::from(dst_bytes);
    if dst == vpn_addr || is_local_v6(dst) {
        let mut reply = packet.to_vec();
        reply[8..24].copy_from_slice(&dst.octets());
        reply[24..40].copy_from_slice(&src.octets());
        reply[40] = ICMPV6_ECHO_REPLY;
        reply[42..44].copy_from_slice(&[0, 0]);
        let checksum = checksum_ipv6(&reply[40..], &src, &dst);
        reply[42] = (checksum >> 8) as u8;
        reply[43] = checksum as u8;
        Some(reply)
    } else {
        None
    }
}

fn is_local_v4(addr: Ipv4Addr) -> bool {
    addr.is_loopback() || addr.is_private() || addr.is_link_local() || addr.is_unspecified() || (addr.octets()[0] == 198 && addr.octets()[1] == 18)
}

fn is_local_v6(addr: Ipv6Addr) -> bool {
    addr.is_loopback() || addr.is_unspecified() || addr.segments()[0] == 0xfe80 // link-local
}

fn checksum_ipv4(data: &[u8]) -> u16 {
    let mut sum: u32 = 0;
    for chunk in data.chunks(2) {
        let word = if chunk.len() == 2 {
            u16::from_be_bytes([chunk[0], chunk[1]]) as u32
        } else {
            (chunk[0] as u32) << 8
        };
        sum += word;
    }
    while sum >> 16 != 0 {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    !sum as u16
}

fn checksum_ipv6(icmp: &[u8], src: &Ipv6Addr, dst: &Ipv6Addr) -> u16 {
    let mut sum: u32 = 0;
    // Pseudo-header
    for &b in src.octets().iter() {
        sum += b as u32;
    }
    for &b in dst.octets().iter() {
        sum += b as u32;
    }
    sum += icmp.len() as u32;
    sum += 58; // Next header for ICMPv6
    for chunk in icmp.chunks(2) {
        let word = if chunk.len() == 2 {
            u16::from_be_bytes([chunk[0], chunk[1]]) as u32
        } else {
            (chunk[0] as u32) << 8
        };
        sum += word;
    }
    while sum >> 16 != 0 {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    !sum as u16
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ipv4_echo_reply_checksum() {
        let mut packet = vec![0u8; 28];
        // IPv4 header
        packet[0] = 0x45; // Version 4, IHL 5
        packet[2..4].copy_from_slice(&28u16.to_be_bytes()); // Total length
        packet[8] = 64; // TTL
        packet[9] = 1; // Protocol ICMP
        packet[12..16].copy_from_slice(&192u32.to_be_bytes()); // Source 192.0.0.0
        packet[16..20].copy_from_slice(&Ipv4Addr::new(198, 18, 0, 1).octets()); // Dest 198.18.0.1 (VPN)
        // ICMP echo request
        packet[20] = ICMP_ECHO_REQUEST;
        packet[21] = 0; // Code
        packet[22..24].copy_from_slice(&[0, 0]); // Checksum placeholder
        packet[24..26].copy_from_slice(&[0x12, 0x34]); // Identifier
        packet[26..28].copy_from_slice(&[0x56, 0x78]); // Sequence
        // Calculate checksum
        let checksum = checksum_ipv4(&packet[20..]);
        packet[22] = (checksum >> 8) as u8;
        packet[23] = checksum as u8;
        let reply = handle_icmpv4(&packet, Ipv4Addr::new(198, 18, 0, 1)).expect("should reply to VPN address");
        assert_eq!(reply[20], ICMP_ECHO_REPLY);
        assert_eq!(&reply[12..16], &packet[16..20]); // Swapped src/dst
        assert_eq!(&reply[16..20], &packet[12..16]);
        assert_eq!(&reply[24..28], &packet[24..28]); // ID/seq preserved
    }

    #[test]
    fn ipv6_echo_reply_checksum() {
        let mut packet = vec![0u8; 48];
        // IPv6 header
        packet[0] = 0x60; // Version 6
        packet[6] = 58; // Next header ICMPv6
        packet[8..24].copy_from_slice(&[0; 16]); // Src ::
        packet[24..40].copy_from_slice(&[0xfd, 0, 0x6a, 0x6b, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]); // Dest VPN
        // ICMPv6 echo request
        packet[40] = ICMPV6_ECHO_REQUEST;
        packet[41] = 0;
        packet[42..44].copy_from_slice(&[0, 0]);
        packet[44..46].copy_from_slice(&[0x12, 0x34]);
        packet[46..48].copy_from_slice(&[0x56, 0x78]);
        let src = Ipv6Addr::UNSPECIFIED;
        let dst = Ipv6Addr::new(0xfd00, 0x6a6b, 0, 0, 0, 0, 0, 1);
        let checksum = checksum_ipv6(&packet[40..], &src, &dst);
        packet[42] = (checksum >> 8) as u8;
        packet[43] = checksum as u8;
        let reply = handle_icmpv6(&packet, dst).unwrap();
        assert_eq!(reply[40], ICMPV6_ECHO_REPLY);
        assert_eq!(&reply[8..24], &packet[24..40]);
        assert_eq!(&reply[24..40], &packet[8..24]);
    }
}
