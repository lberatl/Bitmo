//! Accumulates F1 24/25 packets into a JSON snapshot for the phone.

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;
use std::time::Instant;

use serde_json::{Map, Value};

use crate::protocol::{
    self as P, CarLap, CarStatus, CarTelemetry, SessionData, GAME_FORMATS, MAX_CARS, PID_DAMAGE,
    PID_LAP, PID_SESSION, PID_STATUS, PID_TELEM,
};

pub const ERS_MAX_J: f64 = 4_000_000.0;

/// Process-wide monotonic clock in seconds (offset by +10s so initial `0.0` timestamps are stale).
pub fn monotonic_now() -> f64 {
    static ORIGIN: OnceLock<Instant> = OnceLock::new();
    ORIGIN.get_or_init(Instant::now).elapsed().as_secs_f64() + 10.0
}

/// Round to `decimals` fractional digits using round-half-to-even (matching Python `round(x, n)`).
pub fn round_n(x: f64, decimals: u32) -> f64 {
    if !x.is_finite() {
        return 0.0;
    }
    let factor = 10_f64.powi(decimals as i32);
    let r = (x * factor).round_ties_even() / factor;
    if r == 0.0 {
        0.0
    } else {
        r
    }
}

pub fn compound_name(c: u8) -> Option<&'static str> {
    match c {
        16 => Some("SOFT"),
        17 => Some("MEDIUM"),
        18 => Some("HARD"),
        7 => Some("INTER"),
        8 => Some("WET"),
        _ => None,
    }
}

pub fn flag_name(f: i8) -> Option<&'static str> {
    match f {
        1 => Some("GREEN"),
        2 => Some("BLUE"),
        3 => Some("YELLOW"),
        4 => Some("RED"),
        _ => None,
    }
}

pub fn safety_car_name(s: u8) -> Option<&'static str> {
    match s {
        1 => Some("SC"),
        2 => Some("VSC"),
        3 => Some("FORMATION"),
        _ => None,
    }
}

pub fn session_name(t: u8) -> Option<&'static str> {
    match t {
        1..=4 => Some("PRACTICE"),
        5..=9 => Some("QUALI"),
        10..=14 => Some("SPRINT SHOOTOUT"),
        15..=17 => Some("RACE"),
        18 => Some("TIME TRIAL"),
        _ => None,
    }
}

#[inline]
pub fn ms(msp: u16, minp: u8) -> u32 {
    msp as u32 + (minp as u32) * 60_000
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum WarnKey {
    Format(u16),
    Size(u8),
}

pub struct GameState {
    tel: Option<CarTelemetry>,
    lap: Option<CarLap>,
    stat: Option<CarStatus>,
    sess: Option<SessionData>,
    wear: Option<[f32; 4]>,
    best_ms: Option<u32>,
    ref_trace: Option<HashMap<i32, u32>>,
    trace: HashMap<i32, u32>,
    cur_lap: Option<u8>,
    invalid: bool,
    cars: [(u8, u32); MAX_CARS],
    car_count: usize,
    has_cars: bool,
    uid: Option<u64>,
    delta: Option<i64>,
    last_rx: Option<f64>,
    warned: HashSet<WarnKey>,
}

impl Default for GameState {
    fn default() -> Self {
        Self::new()
    }
}

impl GameState {
    pub fn new() -> Self {
        Self {
            tel: None,
            lap: None,
            stat: None,
            sess: None,
            wear: None,
            best_ms: None,
            ref_trace: None,
            trace: HashMap::new(),
            cur_lap: None,
            invalid: false,
            cars: [(0, 0); MAX_CARS],
            car_count: 0,
            has_cars: false,
            uid: None,
            delta: None,
            last_rx: None,
            warned: HashSet::new(),
        }
    }

    pub fn reset(&mut self) {
        self.tel = None;
        self.lap = None;
        self.stat = None;
        self.sess = None;
        self.wear = None;
        self.best_ms = None;
        self.ref_trace = None;
        self.trace.clear();
        self.cur_lap = None;
        self.invalid = false;
        self.cars = [(0, 0); MAX_CARS];
        self.car_count = 0;
        self.has_cars = false;
        self.uid = None;
        self.delta = None;
    }

    pub fn live(&self, now: Option<f64>) -> bool {
        let now = now.unwrap_or_else(monotonic_now);
        self.last_rx.is_some_and(|rx| (now - rx) < 1.0)
    }

    pub fn feed(&mut self, d: &[u8]) -> bool {
        self.feed_at(d, None)
    }

    pub fn feed_at(&mut self, d: &[u8], now: Option<f64>) -> bool {
        let Some(h) = P::header(d) else {
            return false;
        };
        if !GAME_FORMATS.contains(&h.format) {
            self.warn(
                WarnKey::Format(h.format),
                &format!(
                    "packetFormat {} not supported (need one of {:?})",
                    h.format, GAME_FORMATS
                ),
            );
            return false;
        }
        if !P::size_ok_for(d, h.format, h.pid) {
            self.warn(
                WarnKey::Size(h.pid),
                &format!(
                    "packet {} (format {}) has unexpected size {}; ignored",
                    h.pid,
                    h.format,
                    d.len()
                ),
            );
            return false;
        }
        if let Some(prev_uid) = self.uid {
            if h.uid != prev_uid {
                self.reset();
            }
        }
        self.uid = Some(h.uid);
        self.last_rx = Some(now.unwrap_or_else(monotonic_now));

        let n_cars = P::n_cars_for(h.format);
        let p = h.player as usize;
        if p >= n_cars {
            return false;
        }
        match h.pid {
            PID_TELEM => {
                let Some(tel) = P::car_telemetry_for(d, h.format, p) else {
                    return false;
                };
                self.tel = Some(tel);
            }
            PID_STATUS => {
                let Some(st) = P::car_status_for(d, h.format, p) else {
                    return false;
                };
                self.stat = Some(st);
            }
            PID_SESSION => {
                let Some(se) = P::session(d) else {
                    return false;
                };
                self.sess = Some(se);
            }
            PID_LAP => {
                if !self.update_lap(d, n_cars, p) {
                    return false;
                }
            }
            PID_DAMAGE => {
                let Some((_, wear)) = P::tyre_wear_for(d, h.format, p) else {
                    return false;
                };
                self.wear = Some(wear);
            }
            _ => return false,
        }
        true
    }

    fn warn(&mut self, key: WarnKey, msg: &str) {
        if self.warned.insert(key) {
            println!("[warn] {msg}");
        }
    }

    fn update_lap(&mut self, d: &[u8], n_cars: usize, p: usize) -> bool {
        let Some(v) = P::car_lap(d, p) else {
            return false;
        };
        let count = n_cars.min(MAX_CARS);
        for i in 0..count {
            if let Some(c) = P::car_lap(d, i) {
                self.cars[i] = (c.position, ms(c.delta_front_ms, c.delta_front_min));
            }
        }
        self.car_count = count;
        self.has_cars = true;

        let lap_num = v.lap_num;
        let cur = v.cur_lap_ms;
        let dist = v.lap_distance;

        if let Some(prev_lap) = self.cur_lap {
            if lap_num != prev_lap {
                let last = v.last_lap_ms;
                if last > 0 && !self.invalid && self.best_ms.map_or(true, |best| last < best) {
                    self.best_ms = Some(last);
                    self.ref_trace = Some(self.trace.clone());
                }
                self.trace.clear();
                self.invalid = false;
            }
        }
        self.cur_lap = Some(lap_num);
        if v.invalid != 0 {
            self.invalid = true;
        }
        if dist.is_finite() && dist >= 0.0 {
            let bucket = (dist / 10.0).floor() as i32;
            self.trace.insert(bucket, cur);
            self.delta = self
                .ref_trace
                .as_ref()
                .and_then(|r| r.get(&bucket))
                .map(|&ref_ms| cur as i64 - ref_ms as i64);
        } else {
            self.delta = None;
        }
        self.lap = Some(v);
        true
    }

    pub fn snapshot_map(&self) -> Map<String, Value> {
        let mut o = Map::new();
        o.insert("source".to_string(), Value::String("game".to_string()));

        if let Some(t) = &self.tel {
            o.insert("speed".to_string(), Value::from(t.speed));
            o.insert("gear".to_string(), Value::from(t.gear));
            o.insert("rpm".to_string(), Value::from(t.rpm));
            o.insert("revPct".to_string(), Value::from(t.rev_pct));
            o.insert(
                "throttle".to_string(),
                Value::from(round_n(t.throttle as f64, 3)),
            );
            o.insert("brake".to_string(), Value::from(round_n(t.brake as f64, 3)));
            o.insert("steer".to_string(), Value::from(round_n(t.steer as f64, 3)));
            o.insert("drs".to_string(), Value::from(t.drs != 0));
            o.insert("engineTemp".to_string(), Value::from(t.engine_temp));
            // RL, RR, FL, FR -> FL, FR, RL, RR
            o.insert(
                "brakeTemp".to_string(),
                Value::Array(vec![
                    Value::from(t.brake_temp[2]),
                    Value::from(t.brake_temp[3]),
                    Value::from(t.brake_temp[0]),
                    Value::from(t.brake_temp[1]),
                ]),
            );
            o.insert(
                "tyreTemp".to_string(),
                Value::Array(vec![
                    Value::from(t.tyre_surf[2]),
                    Value::from(t.tyre_surf[3]),
                    Value::from(t.tyre_surf[0]),
                    Value::from(t.tyre_surf[1]),
                ]),
            );
        }

        if let Some(s) = &self.stat {
            o.insert("maxRpm".to_string(), Value::from(s.max_rpm));
            o.insert("drsAllowed".to_string(), Value::from(s.drs_allowed != 0));
            o.insert("pitLimiter".to_string(), Value::from(s.pit_limiter != 0));
            o.insert("fuel".to_string(), Value::from(round_n(s.fuel as f64, 2)));
            o.insert(
                "fuelLaps".to_string(),
                Value::from(round_n(s.fuel_laps as f64, 2)),
            );
            o.insert(
                "compound".to_string(),
                compound_name(s.visual_compound)
                    .map(|v| Value::String(v.to_string()))
                    .unwrap_or(Value::Null),
            );
            o.insert("tyreAge".to_string(), Value::from(s.tyre_age));
            o.insert(
                "flag".to_string(),
                flag_name(s.fia_flags)
                    .map(|v| Value::String(v.to_string()))
                    .unwrap_or(Value::Null),
            );
            let ers_pct = round_n(
                ((s.ers_store_energy as f64) / ERS_MAX_J * 100.0).clamp(0.0, 100.0),
                1,
            );
            o.insert("ersPct".to_string(), Value::from(ers_pct));
            o.insert("ersMode".to_string(), Value::from(s.ers_mode));
            o.insert("brakeBias".to_string(), Value::from(s.brake_bias));
        }

        if let Some(se) = &self.sess {
            o.insert("totalLaps".to_string(), Value::from(se.total_laps));
            o.insert(
                "sessionType".to_string(),
                session_name(se.session_type)
                    .map(|v| Value::String(v.to_string()))
                    .unwrap_or(Value::Null),
            );
            o.insert(
                "safetyCar".to_string(),
                safety_car_name(se.safety_car)
                    .map(|v| Value::String(v.to_string()))
                    .unwrap_or(Value::Null),
            );
        }

        if let Some(l) = &self.lap {
            o.insert(
                "lastLapMs".to_string(),
                if l.last_lap_ms != 0 {
                    Value::from(l.last_lap_ms)
                } else {
                    Value::Null
                },
            );
            o.insert("curLapMs".to_string(), Value::from(l.cur_lap_ms));
            let s1 = ms(l.s1_ms, l.s1_min);
            o.insert(
                "s1Ms".to_string(),
                if s1 != 0 {
                    Value::from(s1)
                } else {
                    Value::Null
                },
            );
            let s2 = ms(l.s2_ms, l.s2_min);
            o.insert(
                "s2Ms".to_string(),
                if s2 != 0 {
                    Value::from(s2)
                } else {
                    Value::Null
                },
            );
            o.insert("position".to_string(), Value::from(l.position));
            o.insert("lap".to_string(), Value::from(l.lap_num));
            o.insert("pit".to_string(), Value::from(l.pit));
            o.insert("sector".to_string(), Value::from(l.sector as u16 + 1));
            o.insert("lapInvalid".to_string(), Value::from(l.invalid != 0));
            let ahead = ms(l.delta_front_ms, l.delta_front_min);
            o.insert(
                "gapAheadMs".to_string(),
                if ahead != 0 {
                    Value::from(ahead)
                } else {
                    Value::Null
                },
            );

            if self.has_cars {
                let target_pos = l.position.saturating_add(1);
                if let Some(&(_, df)) = self.cars[..self.car_count]
                    .iter()
                    .find(|&&(pos, _)| pos == target_pos)
                {
                    if df != 0 {
                        o.insert("gapBehindMs".to_string(), Value::from(df));
                    }
                }
            }
            if let Some(best) = self.best_ms {
                if best != 0 {
                    o.insert("bestLapMs".to_string(), Value::from(best));
                }
            }
            if let Some(delta) = self.delta {
                o.insert("deltaMs".to_string(), Value::from(delta));
            }
        }

        if let Some(w) = &self.wear {
            o.insert(
                "tyreWear".to_string(),
                Value::Array(vec![
                    Value::from(round_n(w[2] as f64, 1)),
                    Value::from(round_n(w[3] as f64, 1)),
                    Value::from(round_n(w[0] as f64, 1)),
                    Value::from(round_n(w[1] as f64, 1)),
                ]),
            );
        }

        o
    }

    pub fn snapshot(&self) -> Value {
        Value::Object(self.snapshot_map())
    }
}
