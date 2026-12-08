//! Companion server: game UDP in -> JSON telemetry to phone; phone input -> virtual Xbox pad.

use std::fmt;
use std::fs::{self, File, OpenOptions};
use std::io::{ErrorKind, Write};
use std::net::{IpAddr, SocketAddr, UdpSocket};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{self, RecvTimeoutError};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use serde_json::{Map, Value};

use crate::pad::{load_map, make_pad, Last, Pad, PadInitError, Rumble};
use crate::protocol::{self as P, PhonePacket};
use crate::serial::{SerialEvent, SerialLink};
use crate::state::{monotonic_now, round_n, GameState};

pub const NEUTRAL_AFTER_S: f64 = 0.25;
pub const CLIENT_DROP_S: f64 = 5.0;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Config {
    pub bind: String,
    pub game_port: u16,
    pub control_port: u16,
    pub rate: u32,
    pub serial: Option<String>,
    pub config: Option<PathBuf>,
    pub dry_run: bool,
    pub record: Option<PathBuf>,
    pub replay: Option<PathBuf>,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            bind: "0.0.0.0".to_string(),
            game_port: 20777,
            control_port: 20778,
            rate: 30,
            serial: None,
            config: None,
            dry_run: false,
            record: None,
            replay: None,
        }
    }
}

#[derive(Debug)]
pub enum ServerError {
    Pad(PadInitError),
    Config(String),
    Io(std::io::Error),
}

impl fmt::Display for ServerError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Pad(e) => write!(f, "{e}"),
            Self::Config(e) => write!(f, "{e}"),
            Self::Io(e) => write!(f, "{e}"),
        }
    }
}

impl std::error::Error for ServerError {}

impl From<PadInitError> for ServerError {
    fn from(e: PadInitError) -> Self {
        Self::Pad(e)
    }
}

impl From<std::io::Error> for ServerError {
    fn from(e: std::io::Error) -> Self {
        Self::Io(e)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ClientAddr {
    Udp(SocketAddr),
    Serial,
}

impl fmt::Display for ClientAddr {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Udp(a) => write!(f, "{}:{}", a.ip(), a.port()),
            Self::Serial => write!(f, "bluetooth:0"),
        }
    }
}

pub fn local_ips() -> Vec<String> {
    let mut ips = Vec::new();
    if let Ok(ifaces) = local_ip_address::list_afinet_netifas() {
        for (_, ip) in ifaces {
            if let IpAddr::V4(v4) = ip {
                if !v4.is_loopback() && !v4.is_unspecified() {
                    ips.push(v4.to_string());
                }
            }
        }
    }
    ips.sort();
    ips.dedup();
    ips
}

enum Event {
    Game(Vec<u8>),
    Control(Vec<u8>, SocketAddr),
    SerialFrame(Vec<u8>),
    SerialClosed,
    Replay(Map<String, Value>),
}

type ReplayRow = (f64, Map<String, Value>);

fn load_replay_rows(path: &Path) -> Result<Vec<ReplayRow>, ServerError> {
    let content = fs::read_to_string(path).map_err(ServerError::Io)?;
    let mut rows = Vec::new();
    for (idx, line) in content.lines().enumerate() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let val: Value = serde_json::from_str(trimmed).map_err(|e| {
            ServerError::Config(format!(
                "invalid JSON in replay '{}' line {}: {e}",
                path.display(),
                idx + 1
            ))
        })?;
        let Some(obj) = val.as_object() else {
            continue;
        };
        let t = obj.get("t").and_then(Value::as_f64).unwrap_or(0.0);
        let mut clean = Map::new();
        for (k, v) in obj {
            if k != "t" && k != "link" {
                clean.insert(k.clone(), v.clone());
            }
        }
        rows.push((t, clean));
    }
    Ok(rows)
}

#[derive(Clone)]
pub struct ServerHandle {
    stop: Arc<AtomicBool>,
    pad_last: Option<Arc<Mutex<Last>>>,
    lost: Arc<AtomicU64>,
    rumble: Rumble,
}

impl ServerHandle {
    pub fn stop(&self) {
        self.stop.store(true, Ordering::Relaxed);
    }

    pub fn stop_flag(&self) -> Arc<AtomicBool> {
        Arc::clone(&self.stop)
    }

    pub fn pad_last(&self) -> Option<Last> {
        self.pad_last.as_ref().map(|m| *m.lock().unwrap())
    }

    /// The game's current rumble request (tests set it on the dry-run pad through this).
    pub fn rumble(&self) -> Rumble {
        self.rumble.clone()
    }

    pub fn lost(&self) -> u64 {
        self.lost.load(Ordering::Relaxed)
    }
}

pub struct Server {
    cfg: Config,
    state: GameState,
    pad: Box<dyn Pad>,
    pad_last: Option<Arc<Mutex<Last>>>,
    rumble: Rumble,
    sent_rumble: (u8, u8),
    game_sock: Option<UdpSocket>,
    ctl_sock: Option<UdpSocket>,
    client: Option<ClientAddr>,
    last_in: f64,
    active: bool,
    last_seq: Option<u16>,
    echo: u32,
    rx_t: f64,
    recv: u64,
    lost: u64,
    lost_shared: Arc<AtomicU64>,
    loss: f64,
    rec: Option<File>,
    replay_rows: Option<(String, Vec<ReplayRow>)>,
    replay_snap: Option<Map<String, Value>>,
    t0: f64,
    serial: Option<SerialLink>,
    stop: Arc<AtomicBool>,
}

impl Server {
    pub fn new(cfg: Config) -> Result<Self, ServerError> {
        if cfg.rate == 0 {
            return Err(ServerError::Config("--rate must be >= 1".to_string()));
        }
        let bmap = load_map(cfg.config.as_deref()).map_err(ServerError::Config)?;
        let (pad, pad_last) = make_pad(cfg.dry_run, bmap)?;

        let rec = match &cfg.record {
            Some(p) => Some(OpenOptions::new().create(true).append(true).open(p)?),
            None => None,
        };
        let replay_rows = match &cfg.replay {
            Some(p) => Some((p.display().to_string(), load_replay_rows(p)?)),
            None => None,
        };

        let game_sock = UdpSocket::bind((cfg.bind.as_str(), cfg.game_port))?;
        let ctl_sock = UdpSocket::bind((cfg.bind.as_str(), cfg.control_port))?;

        Ok(Self {
            cfg,
            state: GameState::new(),
            rumble: pad.rumble(),
            sent_rumble: (0, 0),
            pad,
            pad_last,
            game_sock: Some(game_sock),
            ctl_sock: Some(ctl_sock),
            client: None,
            last_in: 0.0,
            active: false,
            last_seq: None,
            echo: 0,
            rx_t: 0.0,
            recv: 0,
            lost: 0,
            lost_shared: Arc::new(AtomicU64::new(0)),
            loss: 0.0,
            rec,
            replay_rows,
            replay_snap: None,
            t0: monotonic_now(),
            serial: None,
            stop: Arc::new(AtomicBool::new(false)),
        })
    }

    pub fn handle(&self) -> ServerHandle {
        ServerHandle {
            stop: Arc::clone(&self.stop),
            pad_last: self.pad_last.as_ref().map(Arc::clone),
            lost: Arc::clone(&self.lost_shared),
            rumble: self.rumble.clone(),
        }
    }

    pub fn spawn(self) -> (ServerHandle, JoinHandle<Result<(), ServerError>>) {
        let h = self.handle();
        let j = thread::spawn(move || self.run());
        (h, j)
    }

    pub fn snapshot(&self, now: f64) -> Map<String, Value> {
        let live = self.state.live(Some(now));
        let mut snap = if let Some(rep) = &self.replay_snap {
            let mut m = rep.clone();
            m.insert("source".to_string(), Value::String("replay".to_string()));
            m
        } else if live {
            self.state.snapshot_map()
        } else {
            let mut m = Map::new();
            m.insert("source".to_string(), Value::String("none".to_string()));
            m
        };

        let mut link = Map::new();
        link.insert(
            "ack".to_string(),
            Value::from(self.last_seq.unwrap_or(0)),
        );
        link.insert("echo".to_string(), Value::from(self.echo));
        link.insert(
            "hold".to_string(),
            Value::from(((now - self.rx_t) * 1000.0) as i64),
        );
        link.insert("loss".to_string(), Value::from(round_n(self.loss, 1)));
        link.insert("gameLive".to_string(), Value::from(live));
        let (large, small) = self.rumble.get();
        link.insert("rumble".to_string(), Value::from(vec![large, small]));
        snap.insert("link".to_string(), Value::Object(link));
        snap
    }

    pub fn on_input(&mut self, data: &[u8], addr: ClientAddr, now: f64) {
        let Some(pkt) = P::parse_phone_packet(data) else {
            return;
        };
        let (typ, seq, ts) = match pkt {
            PhonePacket::Wheel { typ, seq, ts, .. } => (typ, seq, ts),
            PhonePacket::Pad { typ, seq, ts, .. } => (typ, seq, ts),
        };
        if self.client.as_ref() != Some(&addr) {
            println!("[link] phone connected: {addr}");
            self.client = Some(addr);
            self.last_seq = None;
        }
        if typ == P::T_BYE {
            self.pad.neutral();
            self.active = false;
            self.last_in = 0.0;
            return;
        }
        if let Some(last) = self.last_seq {
            let diff = seq.wrapping_sub(last);
            if diff == 0 || diff >= 0x8000 {
                return;
            }
            self.lost += (diff - 1) as u64;
            self.lost_shared.store(self.lost, Ordering::Relaxed);
        }
        self.last_seq = Some(seq);
        self.recv += 1;
        self.echo = ts;
        self.rx_t = now;
        self.last_in = now;

        match pkt {
            PhonePacket::Wheel {
                typ,
                steer,
                thr,
                brk,
                btn,
                ..
            } => {
                if !(steer.is_finite() && thr.is_finite() && brk.is_finite()) {
                    return;
                }
                if typ == P::T_INPUT {
                    self.pad.set(
                        steer.clamp(-1.0, 1.0),
                        thr.clamp(0.0, 1.0),
                        brk.clamp(0.0, 1.0),
                        btn & 0x3FFF,
                    );
                    self.active = true;
                }
            }
            PhonePacket::Pad {
                typ,
                lx,
                ly,
                rx,
                ry,
                lt,
                rt,
                btn,
                ..
            } => {
                if ![lx, ly, rx, ry, lt, rt].into_iter().all(f32::is_finite) {
                    return;
                }
                if typ == P::T_PAD {
                    self.pad.set_pad(
                        lx.clamp(-1.0, 1.0),
                        ly.clamp(-1.0, 1.0),
                        rx.clamp(-1.0, 1.0),
                        ry.clamp(-1.0, 1.0),
                        lt.clamp(0.0, 1.0),
                        rt.clamp(0.0, 1.0),
                        btn & 0x7FFF,
                    );
                    self.active = true;
                }
            }
        }
    }

    fn on_serial_closed(&mut self) {
        self.pad.neutral();
        self.active = false;
        if self.client == Some(ClientAddr::Serial) {
            self.client = None;
            println!("[link] bluetooth phone gone");
        }
    }

    fn handle_event(&mut self, ev: Event) {
        let now = monotonic_now();
        match ev {
            Event::Game(pkt) => {
                self.state.feed_at(&pkt, Some(now));
            }
            Event::Control(pkt, addr) => {
                self.on_input(&pkt, ClientAddr::Udp(addr), now);
            }
            Event::SerialFrame(pkt) => {
                self.on_input(&pkt, ClientAddr::Serial, now);
            }
            Event::SerialClosed => {
                self.on_serial_closed();
            }
            Event::Replay(frame) => {
                self.replay_snap = Some(frame);
            }
        }
    }

    fn on_tick(&mut self, interval: f64, nxt: &mut f64, win: &mut f64, ctl_tx: &UdpSocket) {
        let now = monotonic_now();
        if self.active && now - self.last_in > NEUTRAL_AFTER_S {
            self.pad.neutral();
            self.active = false;
            println!("[link] input timeout -> pad neutralised");
        }
        if now - *win >= 2.0 {
            let tot = self.recv + self.lost;
            self.loss = if tot > 0 {
                100.0 * (self.lost as f64) / (tot as f64)
            } else {
                0.0
            };
            self.recv = 0;
            self.lost = 0;
            self.lost_shared.store(0, Ordering::Relaxed);
            *win = now;
        }
        if self.client.is_some() && now - self.last_in > CLIENT_DROP_S {
            self.client = None;
            println!("[link] phone gone");
        }
        // Rumble changes go out on the next 20 ms tick instead of waiting for the telemetry interval
        let rumble = self.rumble.get();
        let rumble_changed = self.client.is_some() && rumble != self.sent_rumble;
        let due = now >= *nxt;
        if due || rumble_changed {
            if due {
                *nxt = now + interval;
            }
            self.sent_rumble = rumble;
            let snap = self.snapshot(now);
            if let (true, Some(rec_file)) = (due, self.rec.as_mut()) {
                if snap.get("source").and_then(Value::as_str) == Some("game") {
                    let mut row = snap.clone();
                    row.insert("t".to_string(), Value::from(round_n(now - self.t0, 3)));
                    if let Ok(line) = serde_json::to_string(&row) {
                        let _ = writeln!(rec_file, "{line}");
                    }
                }
            }
            if let Some(client) = &self.client {
                if let Ok(payload) = serde_json::to_vec(&snap) {
                    match client {
                        ClientAddr::Serial => {
                            if let Some(ser) = &self.serial {
                                ser.send(&payload);
                            }
                        }
                        ClientAddr::Udp(addr) => {
                            let _ = ctl_tx.send_to(&payload, addr);
                        }
                    }
                }
            }
        }
    }

    pub fn run(mut self) -> Result<(), ServerError> {
        let game_sock = self.game_sock.take().expect("game socket initialized");
        let ctl_sock = self.ctl_sock.take().expect("control socket initialized");
        let ctl_tx = ctl_sock.try_clone()?;

        game_sock.set_read_timeout(Some(Duration::from_millis(50)))?;
        ctl_sock.set_read_timeout(Some(Duration::from_millis(50)))?;

        println!(
            "[ready] game telemetry UDP :{} | phone control UDP :{} | {}",
            self.cfg.game_port,
            self.cfg.control_port,
            if self.cfg.dry_run {
                "DRY-RUN"
            } else {
                "virtual Xbox pad"
            }
        );
        let ips = local_ips();
        if !ips.is_empty() {
            println!("[ready] enter one of these on the phone: {}", ips.join(", "));
        }

        let (tx, rx) = mpsc::channel::<Event>();

        if let Some(port) = self.cfg.serial.clone() {
            let ser_tx = tx.clone();
            let ser_stop = Arc::clone(&self.stop);
            self.serial = Some(SerialLink::start(port.clone(), ser_stop, move |ev| {
                let msg = match ev {
                    SerialEvent::Frame(f) => Event::SerialFrame(f),
                    SerialEvent::Closed => Event::SerialClosed,
                };
                let _ = ser_tx.send(msg);
            }));
            println!("[ready] Bluetooth/serial transport on {port}");
        }

        let replay_handle = if let Some((path_str, rows)) = self.replay_rows.take() {
            println!("[replay] {} frames from {}", rows.len(), path_str);
            if !rows.is_empty() {
                let rep_tx = tx.clone();
                let rep_stop = Arc::clone(&self.stop);
                Some(thread::spawn(move || {
                    let base_t = rows[0].0;
                    while !rep_stop.load(Ordering::Relaxed) {
                        let t0 = Instant::now();
                        for (ft, frame) in &rows {
                            if rep_stop.load(Ordering::Relaxed) {
                                return;
                            }
                            let target = (*ft - base_t).max(0.0);
                            loop {
                                if rep_stop.load(Ordering::Relaxed) {
                                    return;
                                }
                                let elapsed = t0.elapsed().as_secs_f64();
                                if elapsed >= target {
                                    break;
                                }
                                let rem = Duration::from_secs_f64((target - elapsed).min(0.02));
                                thread::sleep(rem);
                            }
                            if rep_tx.send(Event::Replay(frame.clone())).is_err() {
                                return;
                            }
                        }
                    }
                }))
            } else {
                None
            }
        } else {
            None
        };

        let game_stop = Arc::clone(&self.stop);
        let game_tx = tx.clone();
        let game_handle = thread::spawn(move || {
            let mut buf = [0u8; 4096];
            while !game_stop.load(Ordering::Relaxed) {
                match game_sock.recv_from(&mut buf) {
                    Ok((n, _)) => {
                        if game_tx.send(Event::Game(buf[..n].to_vec())).is_err() {
                            break;
                        }
                    }
                    Err(e)
                        if matches!(
                            e.kind(),
                            ErrorKind::TimedOut
                                | ErrorKind::WouldBlock
                                | ErrorKind::Interrupted
                                | ErrorKind::ConnectionReset
                        ) => {}
                    Err(_) => thread::sleep(Duration::from_millis(5)),
                }
            }
        });

        let ctl_stop = Arc::clone(&self.stop);
        let ctl_tx_ev = tx;
        let ctl_handle = thread::spawn(move || {
            let mut buf = [0u8; 512];
            while !ctl_stop.load(Ordering::Relaxed) {
                match ctl_sock.recv_from(&mut buf) {
                    Ok((n, addr)) => {
                        if ctl_tx_ev
                            .send(Event::Control(buf[..n].to_vec(), addr))
                            .is_err()
                        {
                            break;
                        }
                    }
                    Err(e)
                        if matches!(
                            e.kind(),
                            ErrorKind::TimedOut
                                | ErrorKind::WouldBlock
                                | ErrorKind::Interrupted
                                | ErrorKind::ConnectionReset
                        ) => {}
                    Err(_) => thread::sleep(Duration::from_millis(5)),
                }
            }
        });

        let interval = 1.0 / (self.cfg.rate.max(1) as f64);
        let mut nxt = 0.0_f64;
        let mut win = monotonic_now();
        let tick_dur = Duration::from_millis(20);
        let mut next_tick = Instant::now() + tick_dur;

        while !self.stop.load(Ordering::Relaxed) {
            let wait = next_tick.saturating_duration_since(Instant::now());
            if !wait.is_zero() {
                match rx.recv_timeout(wait) {
                    Ok(ev) => self.handle_event(ev),
                    Err(RecvTimeoutError::Timeout) => {}
                    Err(RecvTimeoutError::Disconnected) => break,
                }
            }
            while let Ok(ev) = rx.try_recv() {
                self.handle_event(ev);
            }
            if Instant::now() >= next_tick {
                next_tick = Instant::now() + tick_dur;
                self.on_tick(interval, &mut nxt, &mut win, &ctl_tx);
            }
        }

        self.pad.close();
        if let Some(mut ser) = self.serial.take() {
            ser.shutdown();
        }
        if let Some(rec_file) = self.rec.as_mut() {
            let _ = rec_file.flush();
        }
        let _ = game_handle.join();
        let _ = ctl_handle.join();
        if let Some(rh) = replay_handle {
            let _ = rh.join();
        }
        Ok(())
    }
}
