use serde_json::json;
use bitmo_companion::protocol::{self as P, HEADER_SIZE, LAP_SIZE, N_CARS, STATUS_SIZE, TELEM_SIZE};
use bitmo_companion::state::GameState;

pub fn hdr(pid: u8, uid: u64, player: u8, fmt: u16) -> Vec<u8> {
    let mut b = Vec::with_capacity(HEADER_SIZE);
    b.extend_from_slice(&fmt.to_le_bytes());
    b.push((fmt.wrapping_sub(2000)) as u8);
    b.push(1);
    b.push(0);
    b.push(1);
    b.push(pid);
    b.extend_from_slice(&uid.to_le_bytes());
    b.extend_from_slice(&1.0_f32.to_le_bytes());
    b.extend_from_slice(&1_u32.to_le_bytes());
    b.extend_from_slice(&1_u32.to_le_bytes());
    b.push(player);
    b.push(255);
    assert_eq!(b.len(), HEADER_SIZE);
    b
}

pub fn telem_pkt(player: u8, speed: u16, gear: i8, rpm: u16) -> Vec<u8> {
    let mut out = hdr(6, 1, player, 2024);
    for i in 0..N_CARS {
        let mut c = Vec::with_capacity(TELEM_SIZE);
        let sp = if i == player as usize { speed } else { 0 };
        c.extend_from_slice(&sp.to_le_bytes());
        c.extend_from_slice(&0.8_f32.to_le_bytes());
        c.extend_from_slice(&(-0.25_f32).to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.push(0);
        c.push(gear as u8);
        c.extend_from_slice(&rpm.to_le_bytes());
        c.push(1);
        c.push(85);
        c.extend_from_slice(&0_u16.to_le_bytes());
        for bt in [100_u16, 101, 102, 103] {
            c.extend_from_slice(&bt.to_le_bytes());
        }
        c.extend_from_slice(&[90, 91, 92, 93]);
        c.extend_from_slice(&[100, 100, 100, 100]);
        c.extend_from_slice(&105_u16.to_le_bytes());
        for pr in [22.5_f32, 22.5, 22.5, 22.5] {
            c.extend_from_slice(&pr.to_le_bytes());
        }
        c.extend_from_slice(&[0, 0, 0, 0]);
        assert_eq!(c.len(), TELEM_SIZE);
        out.extend_from_slice(&c);
    }
    out.extend_from_slice(&[0, 0, 0]);
    out
}

#[allow(clippy::too_many_arguments)]
pub fn lap_pkt(
    lap: u8,
    cur: u32,
    last: u32,
    dist: f32,
    pos: u8,
    invalid: u8,
    player: u8,
    uid: u64,
) -> Vec<u8> {
    let mut out = hdr(2, uid, player, 2024);
    for i in 0..N_CARS {
        let p = if i == player as usize {
            pos
        } else if i == 7 {
            pos + 1
        } else {
            20
        };
        let df: u16 = if i == player as usize { 0 } else { 1234 };
        let delta_front_ms: u16 = if i != player as usize {
            df % 60000
        } else {
            2500
        };

        let mut c = Vec::with_capacity(LAP_SIZE);
        let last_v = if i == player as usize { last } else { 0 };
        let cur_v = if i == player as usize { cur } else { 0 };
        c.extend_from_slice(&last_v.to_le_bytes());
        c.extend_from_slice(&cur_v.to_le_bytes());
        // s1 (H, B), s2 (H, B), delta_front (H, B), delta_leader (H, B)
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.push(0);
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.push(0);
        c.extend_from_slice(&delta_front_ms.to_le_bytes());
        c.push(0);
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.push(0);
        // 3 floats
        c.extend_from_slice(&dist.to_le_bytes());
        c.extend_from_slice(&dist.to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        // 15 bytes
        c.extend_from_slice(&[p, lap, 0, 0, 1, invalid, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
        // HH, B, f, B
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.push(0);
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.push(0);
        assert_eq!(c.len(), LAP_SIZE);
        out.extend_from_slice(&c);
    }
    out.extend_from_slice(&[0, 0]);
    out
}

pub fn status_pkt(player: u8) -> Vec<u8> {
    let mut out = hdr(7, 1, player, 2024);
    for _ in 0..N_CARS {
        let mut c = Vec::with_capacity(STATUS_SIZE);
        c.extend_from_slice(&[1, 0, 1, 56, 0]);
        c.extend_from_slice(&42.5_f32.to_le_bytes());
        c.extend_from_slice(&110.0_f32.to_le_bytes());
        c.extend_from_slice(&18.4_f32.to_le_bytes());
        c.extend_from_slice(&13000_u16.to_le_bytes());
        c.extend_from_slice(&4000_u16.to_le_bytes());
        c.push(8);
        c.push(1);
        c.extend_from_slice(&0_u16.to_le_bytes());
        c.extend_from_slice(&[16, 16, 7]);
        c.push(1_i8 as u8);
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.extend_from_slice(&2_000_000.0_f32.to_le_bytes());
        c.push(2);
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.push(0);
        assert_eq!(c.len(), STATUS_SIZE);
        out.extend_from_slice(&c);
    }
    out
}

#[test]
fn test_sizes_match_f1_24_spec() {
    assert_eq!(P::HEADER_SIZE, 29);
    assert_eq!(P::TELEM_SIZE, 60);
    assert_eq!(P::LAP_SIZE, 57);
    assert_eq!(P::STATUS_SIZE, 55);
    assert_eq!(P::INPUT_SIZE, 27);
    assert_eq!(P::PAD_SIZE, 39);
    assert_eq!(telem_pkt(3, 287, 6, 11200).len(), 1352);
    assert_eq!(lap_pkt(1, 0, 0, 0.0, 4, 0, 3, 1).len(), 1285);
    assert_eq!(status_pkt(3).len(), 1239);
}

#[test]
fn test_snapshot_values() {
    let mut g = GameState::new();
    for pk in [
        telem_pkt(3, 287, 6, 11200),
        status_pkt(3),
        lap_pkt(2, 41000, 90000, 1500.0, 4, 0, 3, 1),
    ] {
        assert!(g.feed(&pk));
    }
    let s = g.snapshot();
    assert_eq!(s["speed"], 287);
    assert_eq!(s["gear"], 6);
    assert_eq!(s["rpm"], 11200);
    assert_eq!(s["tyreTemp"], json!([92, 93, 90, 91])); // FL FR RL RR reordered
    assert_eq!(s["compound"], "SOFT");
    assert_eq!(s["ersPct"], 50.0);
    assert_eq!(s["lap"], 2);
    assert_eq!(s["position"], 4);
    assert_eq!(s["sector"], 2);
    assert_eq!(s["gapBehindMs"], 1234);
    let obj = s.as_object().unwrap();
    assert!(!obj.contains_key("fuelWrong"));
    assert!(!obj.contains_key("bestLapMs"));
}

#[test]
fn test_f1_25_header_accepted_on_same_layout() {
    let mut g = GameState::new();
    let mut pk = telem_pkt(3, 287, 6, 11200);
    pk[0..2].copy_from_slice(&2025_u16.to_le_bytes());
    assert!(g.feed(&pk));
    assert_eq!(g.snapshot()["speed"], 287);
}

#[test]
fn test_f1_26_24_car_packets_parsed() {
    let player: u8 = 23; // index 23 only exists in 24-car 2026 grid
    let mut telem = hdr(6, 99, player, 2026);
    for i in 0..P::N_CARS_2026 {
        let mut c = Vec::with_capacity(P::TELEM_SIZE_2026);
        let sp: u16 = if i == player as usize { 318 } else { 0 };
        c.extend_from_slice(&sp.to_le_bytes());
        c.extend_from_slice(&0.95_f32.to_le_bytes());
        c.extend_from_slice(&0.1_f32.to_le_bytes());
        c.extend_from_slice(&0.0_f32.to_le_bytes());
        c.push(0);
        c.push(8_i8 as u8);
        c.extend_from_slice(&12100_u16.to_le_bytes());
        c.push(1);
        c.push(92);
        c.extend_from_slice(&0_u16.to_le_bytes());
        for bt in [400_u16, 401, 402, 403] {
            c.extend_from_slice(&bt.to_le_bytes());
        }
        c.extend_from_slice(&[95, 96, 97, 98]);
        c.extend_from_slice(&[100, 100, 100, 100]);
        c.push(108_u8); // 2026 engine temp is u8
        for pr in [23.0_f32, 23.0, 23.0, 23.0] {
            c.extend_from_slice(&pr.to_le_bytes());
        }
        c.extend_from_slice(&[0, 0, 0, 0]);
        assert_eq!(c.len(), P::TELEM_SIZE_2026);
        telem.extend_from_slice(&c);
    }
    telem.extend_from_slice(&[0, 0, 0]);
    assert_eq!(telem.len(), 1448);

    let mut lap = hdr(2, 99, player, 2026);
    for i in 0..P::N_CARS_2026 {
        let mut c = vec![0u8; LAP_SIZE];
        if i == player as usize {
            c[4..8].copy_from_slice(&52_340_u32.to_le_bytes());
            c[32] = 2; // P2
            c[33] = 5; // Lap 5
        } else if i == 22 {
            c[14..16].copy_from_slice(&880_u16.to_le_bytes());
            c[32] = 3; // P3 behind player
        }
        lap.extend_from_slice(&c);
    }
    lap.extend_from_slice(&[0, 0]);
    assert_eq!(lap.len(), 1399);

    let mut status = hdr(7, 99, player, 2026);
    for i in 0..P::N_CARS_2026 {
        let mut c = vec![0u8; P::STATUS_SIZE_2026];
        if i == player as usize {
            c[17..19].copy_from_slice(&13500_u16.to_le_bytes());
            c[26] = 17; // MEDIUM
            c[37..41].copy_from_slice(&3_000_000.0_f32.to_le_bytes()); // 75% ERS
        }
        status.extend_from_slice(&c);
    }
    assert_eq!(status.len(), 1445);

    let mut g = GameState::new();
    assert!(g.feed(&telem));
    assert!(g.feed(&lap));
    assert!(g.feed(&status));
    let s = g.snapshot();
    assert_eq!(s["speed"], 318);
    assert_eq!(s["gear"], 8);
    assert_eq!(s["rpm"], 12100);
    assert_eq!(s["engineTemp"], 108);
    assert_eq!(s["tyreTemp"], json!([97, 98, 95, 96]));
    assert_eq!(s["position"], 2);
    assert_eq!(s["lap"], 5);
    assert_eq!(s["gapBehindMs"], 880);
    assert_eq!(s["compound"], "MEDIUM");
    assert_eq!(s["ersPct"], 75.0);

    // 2026 header with old 2024 size must be rejected
    let mut bad = telem_pkt(3, 287, 6, 11200);
    bad[0..2].copy_from_slice(&2026_u16.to_le_bytes());
    assert!(!g.feed(&bad));
}

#[test]
fn test_wrong_format_and_size_rejected() {
    let mut g = GameState::new();
    let mut bad = telem_pkt(3, 287, 6, 11200);
    bad[0..2].copy_from_slice(&2023_u16.to_le_bytes());
    assert!(!g.feed(&bad));

    let truncated = telem_pkt(3, 287, 6, 11200);
    assert!(!g.feed(&truncated[..truncated.len() - 1]));
    assert_eq!(g.snapshot(), json!({"source": "game"}));
}

#[test]
fn test_best_lap_and_delta() {
    let mut g = GameState::new();
    // Lap 1 trace: 20 ms / m
    for d in (0..5000).step_by(50) {
        g.feed(&lap_pkt(1, (d * 20) as u32, 0, d as f32, 4, 0, 3, 1));
    }
    // Completed lap 1 = 100 s
    g.feed(&lap_pkt(2, 0, 100_000, 0.0, 4, 0, 3, 1));
    assert_eq!(g.snapshot()["bestLapMs"], 100_000);

    // Ref at 1000 m = 20000
    g.feed(&lap_pkt(2, 25_200, 0, 1000.0, 4, 0, 3, 1));
    assert_eq!(g.snapshot()["deltaMs"], 25_200 - 20_000);

    for d in (0..5000).step_by(50) {
        let invalid = if d == 100 { 1 } else { 0 };
        g.feed(&lap_pkt(2, (d * 20) as u32, 0, d as f32, 4, invalid, 3, 1));
    }
    // Faster lap 2 (90 s) was invalidated -> ignored
    g.feed(&lap_pkt(3, 0, 90_000, 0.0, 4, 0, 3, 1));
    assert_eq!(g.snapshot()["bestLapMs"], 100_000);
}
