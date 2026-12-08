use std::net::UdpSocket;
use std::thread;
use std::time::Duration;

use serde_json::Value;
use bitmo_companion::pad::Last;
use bitmo_companion::protocol::{self as P, HEADER_SIZE, N_CARS, TELEM_SIZE};
use bitmo_companion::serial::{deframe, encode_frame};
use bitmo_companion::server::{ClientAddr, Config, Server};
use bitmo_companion::state::monotonic_now;

fn telem_pkt(player: u8, speed: u16, gear: i8, rpm: u16) -> Vec<u8> {
    let mut out = Vec::with_capacity(HEADER_SIZE + N_CARS * TELEM_SIZE + 3);
    let fmt: u16 = 2024;
    out.extend_from_slice(&fmt.to_le_bytes());
    out.push(24);
    out.push(1);
    out.push(0);
    out.push(1);
    out.push(6); // PID_TELEM
    out.extend_from_slice(&1_u64.to_le_bytes());
    out.extend_from_slice(&1.0_f32.to_le_bytes());
    out.extend_from_slice(&1_u32.to_le_bytes());
    out.extend_from_slice(&1_u32.to_le_bytes());
    out.push(player);
    out.push(255);

    for i in 0..N_CARS {
        let sp = if i == player as usize { speed } else { 0 };
        out.extend_from_slice(&sp.to_le_bytes());
        out.extend_from_slice(&0.8_f32.to_le_bytes());
        out.extend_from_slice(&(-0.25_f32).to_le_bytes());
        out.extend_from_slice(&0.0_f32.to_le_bytes());
        out.push(0);
        out.push(gear as u8);
        out.extend_from_slice(&rpm.to_le_bytes());
        out.push(1);
        out.push(85);
        out.extend_from_slice(&0_u16.to_le_bytes());
        for bt in [100_u16, 101, 102, 103] {
            out.extend_from_slice(&bt.to_le_bytes());
        }
        out.extend_from_slice(&[90, 91, 92, 93]);
        out.extend_from_slice(&[100, 100, 100, 100]);
        out.extend_from_slice(&105_u16.to_le_bytes());
        for pr in [22.5_f32, 22.5, 22.5, 22.5] {
            out.extend_from_slice(&pr.to_le_bytes());
        }
        out.extend_from_slice(&[0, 0, 0, 0]);
    }
    out.extend_from_slice(&[0, 0, 0]);
    out
}

#[test]
fn test_roundtrip() {
    let cfg = Config {
        bind: "127.0.0.1".to_string(),
        game_port: 28777,
        control_port: 28778,
        rate: 30,
        serial: None,
        config: None,
        dry_run: true,
        record: None,
        replay: None,
    };

    let srv = Server::new(cfg).expect("server init");
    let (handle, join) = srv.spawn();
    thread::sleep(Duration::from_millis(100));

    let ph = UdpSocket::bind("127.0.0.1:0").unwrap();
    ph.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
    let game = UdpSocket::bind("127.0.0.1:0").unwrap();

    let inp = |seq: u16, st: f32, th: f32, br: f32, bt: u32, typ: u8| {
        let pkt = P::pack_input(P::MAGIC, typ, seq, 5000 + seq as u32, st, th, br, bt);
        ph.send_to(&pkt, ("127.0.0.1", 28778)).unwrap();
    };

    inp(1, 0.5, 1.0, 0.0, 0b101, P::T_INPUT);
    game.send_to(&telem_pkt(3, 287, 6, 11200), ("127.0.0.1", 28777))
        .unwrap();
    thread::sleep(Duration::from_millis(150));

    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.5, 1.0, 0.0, 5)));

    let mut buf = [0u8; 4096];
    let (n, _) = ph.recv_from(&mut buf).expect("telemetry reply");
    let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
    assert_eq!(j["speed"], 287);
    assert_eq!(j["link"]["echo"], 5001);
    assert_eq!(j["link"]["gameLive"], true);

    // Duplicate + old seq: dropped
    inp(1, -1.0, 0.0, 0.0, 0, P::T_INPUT);
    inp(0, -1.0, 0.0, 0.0, 0, P::T_INPUT);
    thread::sleep(Duration::from_millis(50));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.5, 1.0, 0.0, 5)));

    // Out-of-range clamped + lost count
    inp(4, 9.9, 2.0, -1.0, 0xFFFF, P::T_INPUT);
    thread::sleep(Duration::from_millis(50));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(1.0, 1.0, 0.0, 0x3FFF)));
    assert_eq!(handle.lost(), 2);

    // Watchdog (0.25 s)
    thread::sleep(Duration::from_millis(500));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.0, 0.0, 0.0, 0)));

    // Gamepad frame, clamped
    let pad_pkt = P::pack_pad(
        P::MAGIC,
        P::T_PAD,
        20,
        7000,
        0.5,
        -0.5,
        1.5,
        0.0,
        1.0,
        0.0,
        0b101,
    );
    ph.send_to(&pad_pkt, ("127.0.0.1", 28778)).unwrap();
    thread::sleep(Duration::from_millis(50));
    assert_eq!(
        handle.pad_last(),
        Some(Last::Pad(0.5, -0.5, 1.0, 0.0, 1.0, 0.0, 5))
    );

    // Watchdog covers pad frames too
    thread::sleep(Duration::from_millis(500));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.0, 0.0, 0.0, 0)));

    // BYE neutralises immediately
    inp(25, 0.3, 0.3, 0.0, 0, P::T_INPUT);
    thread::sleep(Duration::from_millis(50));
    inp(26, 0.0, 0.0, 0.0, 0, P::T_BYE);
    thread::sleep(Duration::from_millis(50));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.0, 0.0, 0.0, 0)));

    // Game stream stopped (> 1.0 s) -> gameLive becomes false, no stale telemetry fields
    thread::sleep(Duration::from_millis(1200));
    ph.set_read_timeout(Some(Duration::from_millis(100))).unwrap();
    while ph.recv_from(&mut buf).is_ok() {}

    inp(27, 0.0, 0.0, 0.0, 0, P::T_HELLO);
    ph.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
    let (n2, _) = ph.recv_from(&mut buf).expect("post-timeout telemetry");
    let j2: Value = serde_json::from_slice(&buf[..n2]).unwrap();
    assert_eq!(j2["source"], "none");
    assert_eq!(j2["link"]["gameLive"], false);
    assert!(j2.get("speed").is_none());

    handle.stop();
    join.join().unwrap().unwrap();
}

#[test]
fn test_hello_gets_telemetry_reply_for_discovery() {
    let cfg = Config {
        bind: "127.0.0.1".to_string(),
        game_port: 28977,
        control_port: 28978,
        rate: 30,
        serial: None,
        config: None,
        dry_run: true,
        record: None,
        replay: None,
    };

    let srv = Server::new(cfg).expect("server init");
    let (handle, join) = srv.spawn();
    thread::sleep(Duration::from_millis(100));

    let s = UdpSocket::bind("127.0.0.1:0").unwrap();
    s.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
    let hello = P::pack_input(P::MAGIC, P::T_HELLO, 1, 1, 0.0, 0.0, 0.0, 0);
    s.send_to(&hello, ("127.0.0.1", 28978)).unwrap();

    let mut buf = [0u8; 4096];
    let (n, frm) = s.recv_from(&mut buf).expect("hello reply");
    assert_eq!(frm.ip().to_string(), "127.0.0.1");
    let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
    assert!(j.get("link").is_some());
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.0, 0.0, 0.0, 0)));

    handle.stop();
    join.join().unwrap().unwrap();
}

#[test]
fn test_nan_and_inf_inputs_rejected() {
    let cfg = Config {
        bind: "127.0.0.1".to_string(),
        game_port: 29077,
        control_port: 29078,
        rate: 30,
        serial: None,
        config: None,
        dry_run: true,
        record: None,
        replay: None,
    };

    let srv = Server::new(cfg).expect("server init");
    let (handle, join) = srv.spawn();
    thread::sleep(Duration::from_millis(50));

    let s = UdpSocket::bind("127.0.0.1:0").unwrap();
    let valid = P::pack_input(P::MAGIC, P::T_INPUT, 1, 100, 0.25, 0.5, 0.0, 1);
    s.send_to(&valid, ("127.0.0.1", 29078)).unwrap();
    thread::sleep(Duration::from_millis(40));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.25, 0.5, 0.0, 1)));

    let nan_pkt = P::pack_input(P::MAGIC, P::T_INPUT, 2, 110, f32::NAN, 1.0, 0.0, 2);
    let inf_pkt = P::pack_pad(
        P::MAGIC,
        P::T_PAD,
        3,
        120,
        f32::INFINITY,
        0.0,
        0.0,
        0.0,
        0.0,
        0.0,
        1,
    );
    s.send_to(&nan_pkt, ("127.0.0.1", 29078)).unwrap();
    s.send_to(&inf_pkt, ("127.0.0.1", 29078)).unwrap();
    thread::sleep(Duration::from_millis(40));
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.25, 0.5, 0.0, 1)));

    handle.stop();
    join.join().unwrap().unwrap();
}

#[test]
fn test_serial_framing_with_server_state() {
    let cfg = Config {
        bind: "127.0.0.1".to_string(),
        game_port: 29177,
        control_port: 29178,
        rate: 30,
        serial: None,
        config: None,
        dry_run: true,
        record: None,
        replay: None,
    };

    let mut srv = Server::new(cfg).expect("server init");
    let handle = srv.handle();

    // 2 garbage bytes, then a valid INPUT frame (mirrors Python test_bluetooth_serial_framing)
    let pk = P::pack_input(P::MAGIC, P::T_INPUT, 1, 4242, 0.25, 0.5, 0.0, 2);
    let mut rx_buf = vec![0xff, 0x00, pk.len() as u8];
    rx_buf.extend_from_slice(&pk);

    for frame in deframe(&mut rx_buf) {
        srv.on_input(&frame, ClientAddr::Serial, monotonic_now());
    }
    assert_eq!(handle.pad_last(), Some(Last::Wheel(0.25, 0.5, 0.0, 2)));

    let snap_bytes = serde_json::to_vec(&srv.snapshot(monotonic_now())).unwrap();
    let wire = encode_frame(&snap_bytes);
    let n = u16::from_le_bytes([wire[0], wire[1]]) as usize;
    let j: Value = serde_json::from_slice(&wire[2..2 + n]).unwrap();
    assert_eq!(j["link"]["echo"], 4242);

    // Followed by a PAD frame
    let pp = P::pack_pad(P::MAGIC, P::T_PAD, 2, 4300, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1);
    rx_buf.push(pp.len() as u8);
    rx_buf.extend_from_slice(&pp);
    for frame in deframe(&mut rx_buf) {
        srv.on_input(&frame, ClientAddr::Serial, monotonic_now());
    }
    assert_eq!(
        handle.pad_last(),
        Some(Last::Pad(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1))
    );
}

#[test]
fn test_record_and_replay_roundtrip() {
    let tmp_path = std::env::temp_dir().join(format!(
        "bitmo_companion_test_{}.jsonl",
        std::process::id()
    ));
    let _ = std::fs::remove_file(&tmp_path);

    {
        let cfg = Config {
            bind: "127.0.0.1".to_string(),
            game_port: 29277,
            control_port: 29278,
            rate: 30,
            serial: None,
            config: None,
            dry_run: true,
            record: Some(tmp_path.clone()),
            replay: None,
        };
        let srv = Server::new(cfg).unwrap();
        let (handle, join) = srv.spawn();
        let game = UdpSocket::bind("127.0.0.1:0").unwrap();
        game.send_to(&telem_pkt(3, 305, 8, 11800), ("127.0.0.1", 29277))
            .unwrap();
        thread::sleep(Duration::from_millis(120));
        handle.stop();
        join.join().unwrap().unwrap();
    }

    let recorded = std::fs::read_to_string(&tmp_path).expect("recorded file");
    assert!(!recorded.trim().is_empty());

    {
        let cfg = Config {
            bind: "127.0.0.1".to_string(),
            game_port: 29377,
            control_port: 29378,
            rate: 30,
            serial: None,
            config: None,
            dry_run: true,
            record: None,
            replay: Some(tmp_path.clone()),
        };
        let srv = Server::new(cfg).unwrap();
        let (handle, join) = srv.spawn();
        thread::sleep(Duration::from_millis(80));

        let ph = UdpSocket::bind("127.0.0.1:0").unwrap();
        ph.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
        let hello = P::pack_input(P::MAGIC, P::T_HELLO, 1, 99, 0.0, 0.0, 0.0, 0);
        ph.send_to(&hello, ("127.0.0.1", 29378)).unwrap();

        let mut buf = [0u8; 4096];
        let (n, _) = ph.recv_from(&mut buf).expect("replay reply");
        let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
        assert_eq!(j["source"], "replay");
        assert_eq!(j["speed"], 305);
        assert!(j.get("t").is_none());
        assert_eq!(j["link"]["echo"], 99);

        handle.stop();
        join.join().unwrap().unwrap();
    }

    let _ = std::fs::remove_file(&tmp_path);
}

#[test]
fn test_game_rumble_reaches_phone_quickly() {
    let cfg = Config {
        bind: "127.0.0.1".to_string(),
        game_port: 29477,
        control_port: 29478,
        rate: 1, // telemetry every second: a rumble change must not wait for it
        serial: None,
        config: None,
        dry_run: true,
        record: None,
        replay: None,
    };
    let srv = Server::new(cfg).expect("server init");
    let (handle, join) = srv.spawn();
    thread::sleep(Duration::from_millis(100));

    let ph = UdpSocket::bind("127.0.0.1:0").unwrap();
    ph.set_read_timeout(Some(Duration::from_millis(1500))).unwrap();
    let pkt = P::pack_input(P::MAGIC, P::T_HELLO, 1, 1, 0.0, 0.0, 0.0, 0);
    ph.send_to(&pkt, ("127.0.0.1", 29478)).unwrap();
    let mut buf = [0u8; 4096];
    let (n, _) = ph.recv_from(&mut buf).expect("first reply (next 1 s telemetry tick)");
    // From here the next telemetry tick is about 1 s away, so anything within 300 ms is the rumble push
    ph.set_read_timeout(Some(Duration::from_millis(300))).unwrap();
    let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
    assert_eq!(j["link"]["rumble"], serde_json::json!([0, 0]));

    handle.rumble().set(200, 40);
    let (n, _) = ph.recv_from(&mut buf).expect("rumble reply well before the 1 s telemetry tick");
    let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
    assert_eq!(j["link"]["rumble"], serde_json::json!([200, 40]));

    handle.rumble().set(0, 0);
    let (n, _) = ph.recv_from(&mut buf).expect("rumble stop reply");
    let j: Value = serde_json::from_slice(&buf[..n]).unwrap();
    assert_eq!(j["link"]["rumble"], serde_json::json!([0, 0]));

    handle.stop();
    join.join().unwrap().unwrap();
}
