//! F1 24/25/26 UDP telemetry packet layouts and phone<->PC wire format.

pub const GAME_FORMATS: [u16; 3] = [2024, 2025, 2026];
pub const HEADER_SIZE: usize = 29;
pub const N_CARS: usize = 22;
pub const N_CARS_2026: usize = 24;
pub const MAX_CARS: usize = 24;

pub const PID_SESSION: u8 = 1;
pub const PID_LAP: u8 = 2;
pub const PID_TELEM: u8 = 6;
pub const PID_STATUS: u8 = 7;
pub const PID_DAMAGE: u8 = 10;

pub const TELEM_SIZE: usize = 60;
pub const TELEM_SIZE_2026: usize = 59; // m_engineTemperature shrunk from u16 to u8
pub const LAP_SIZE: usize = 57;
pub const STATUS_SIZE: usize = 55;
pub const STATUS_SIZE_2026: usize = 59;

pub const EXPECTED_TELEM_PACKET_SIZE: usize = HEADER_SIZE + N_CARS * TELEM_SIZE + 3; // 1352
pub const EXPECTED_LAP_PACKET_SIZE: usize = HEADER_SIZE + N_CARS * LAP_SIZE + 2; // 1285
pub const EXPECTED_STATUS_PACKET_SIZE: usize = HEADER_SIZE + N_CARS * STATUS_SIZE; // 1239

pub const EXPECTED_TELEM_PACKET_SIZE_2026: usize = HEADER_SIZE + N_CARS_2026 * TELEM_SIZE_2026 + 3; // 1448
pub const EXPECTED_LAP_PACKET_SIZE_2026: usize = HEADER_SIZE + N_CARS_2026 * LAP_SIZE + 2; // 1399
pub const EXPECTED_STATUS_PACKET_SIZE_2026: usize = HEADER_SIZE + N_CARS_2026 * STATUS_SIZE_2026; // 1445

#[inline]
pub fn n_cars_for(format: u16) -> usize {
    if format >= 2026 {
        N_CARS_2026
    } else {
        N_CARS
    }
}

// Phone -> PC wire packets (little-endian)
pub const INPUT_SIZE: usize = 27;
pub const PAD_SIZE: usize = 39;
pub const MAGIC: &[u8; 4] = b"F1W1";

pub const T_HELLO: u8 = 1;
pub const T_INPUT: u8 = 2;
pub const T_BYE: u8 = 3;
pub const T_PAD: u8 = 4;

pub const GAMEPAD_BUTTONS: [&str; 15] = [
    "A",
    "B",
    "X",
    "Y",
    "LEFT_SHOULDER",
    "RIGHT_SHOULDER",
    "LEFT_THUMB",
    "RIGHT_THUMB",
    "START",
    "BACK",
    "GUIDE",
    "DPAD_UP",
    "DPAD_DOWN",
    "DPAD_LEFT",
    "DPAD_RIGHT",
];

pub const BUTTONS: [&str; 14] = [
    "UPSHIFT",
    "DOWNSHIFT",
    "DRS",
    "ERS",
    "PIT_LIMITER",
    "RADIO",
    "LOOK_L",
    "LOOK_R",
    "PAUSE",
    "ROTL_CCW",
    "ROTL_CW",
    "ROTR_CCW",
    "ROTR_CW",
    "MULTI",
];

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PacketHeader {
    pub format: u16,
    pub pid: u8,
    pub uid: u64,
    pub time: f32,
    pub frame: u32,
    pub player: u8,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CarTelemetry {
    pub speed: u16,
    pub throttle: f32,
    pub steer: f32,
    pub brake: f32,
    pub clutch: u8,
    pub gear: i8,
    pub rpm: u16,
    pub drs: u8,
    pub rev_pct: u8,
    pub brake_temp: [u16; 4], // RL, RR, FL, FR
    pub tyre_surf: [u8; 4],   // RL, RR, FL, FR
    pub tyre_inner: [u8; 4],  // RL, RR, FL, FR
    pub engine_temp: u16,
    pub pressure: [f32; 4],   // RL, RR, FL, FR
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CarLap {
    pub last_lap_ms: u32,
    pub cur_lap_ms: u32,
    pub s1_ms: u16,
    pub s1_min: u8,
    pub s2_ms: u16,
    pub s2_min: u8,
    pub delta_front_ms: u16,
    pub delta_front_min: u8,
    pub delta_leader_ms: u16,
    pub delta_leader_min: u8,
    pub lap_distance: f32,
    pub total_distance: f32,
    pub safety_car_delta: f32,
    pub position: u8,
    pub lap_num: u8,
    pub pit: u8,
    pub num_pit_stops: u8,
    pub sector: u8,
    pub invalid: u8,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CarStatus {
    pub traction_control: u8,
    pub anti_lock_brakes: u8,
    pub fuel_mix: u8,
    pub brake_bias: u8,
    pub pit_limiter: u8,
    pub fuel: f32,
    pub fuel_capacity: f32,
    pub fuel_laps: f32,
    pub max_rpm: u16,
    pub idle_rpm: u16,
    pub max_gears: u8,
    pub drs_allowed: u8,
    pub drs_activation_distance: u16,
    pub actual_compound: u8,
    pub visual_compound: u8,
    pub tyre_age: u8,
    pub fia_flags: i8,
    pub engine_power_ice: f32,
    pub engine_power_mguk: f32,
    pub ers_store_energy: f32,
    pub ers_mode: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SessionData {
    pub total_laps: u8,
    pub track_length: u16,
    pub session_type: u8,
    pub safety_car: u8,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum PhonePacket {
    Wheel {
        typ: u8,
        seq: u16,
        ts: u32,
        steer: f32,
        thr: f32,
        brk: f32,
        btn: u32,
    },
    Pad {
        typ: u8,
        seq: u16,
        ts: u32,
        lx: f32,
        ly: f32,
        rx: f32,
        ry: f32,
        lt: f32,
        rt: f32,
        btn: u32,
    },
}

#[inline]
fn le_u16(d: &[u8], o: usize) -> u16 {
    u16::from_le_bytes([d[o], d[o + 1]])
}

#[inline]
fn le_u32(d: &[u8], o: usize) -> u32 {
    u32::from_le_bytes([d[o], d[o + 1], d[o + 2], d[o + 3]])
}

#[inline]
fn le_u64(d: &[u8], o: usize) -> u64 {
    let mut b = [0u8; 8];
    b.copy_from_slice(&d[o..o + 8]);
    u64::from_le_bytes(b)
}

#[inline]
fn le_f32(d: &[u8], o: usize) -> f32 {
    f32::from_le_bytes([d[o], d[o + 1], d[o + 2], d[o + 3]])
}

pub fn header(d: &[u8]) -> Option<PacketHeader> {
    if d.len() < HEADER_SIZE {
        return None;
    }
    Some(PacketHeader {
        format: le_u16(d, 0),
        pid: d[6],
        uid: le_u64(d, 7),
        time: le_f32(d, 15),
        frame: le_u32(d, 19),
        player: d[27],
    })
}

pub fn expected_size_for(format: u16, pid: u8) -> Option<usize> {
    if format >= 2026 {
        match pid {
            PID_TELEM => Some(EXPECTED_TELEM_PACKET_SIZE_2026),
            PID_LAP => Some(EXPECTED_LAP_PACKET_SIZE_2026),
            PID_STATUS => Some(EXPECTED_STATUS_PACKET_SIZE_2026),
            _ => None,
        }
    } else {
        match pid {
            PID_TELEM => Some(EXPECTED_TELEM_PACKET_SIZE),
            PID_LAP => Some(EXPECTED_LAP_PACKET_SIZE),
            PID_STATUS => Some(EXPECTED_STATUS_PACKET_SIZE),
            _ => None,
        }
    }
}

pub fn expected_size(pid: u8) -> Option<usize> {
    expected_size_for(2024, pid)
}

pub fn size_ok_for(d: &[u8], format: u16, pid: u8) -> bool {
    expected_size_for(format, pid).map_or(true, |exp| d.len() == exp)
}

pub fn size_ok(d: &[u8], pid: u8) -> bool {
    size_ok_for(d, 2024, pid)
}

pub fn car_telemetry_for(d: &[u8], format: u16, i: usize) -> Option<CarTelemetry> {
    let is26 = format >= 2026;
    let stride = if is26 { TELEM_SIZE_2026 } else { TELEM_SIZE };
    let o = HEADER_SIZE.checked_add(i.checked_mul(stride)?)?;
    if d.len() < o + stride {
        return None;
    }
    let (engine_temp, po) = if is26 {
        (d[o + 38] as u16, o + 39)
    } else {
        (le_u16(d, o + 38), o + 40)
    };
    Some(CarTelemetry {
        speed: le_u16(d, o),
        throttle: le_f32(d, o + 2),
        steer: le_f32(d, o + 6),
        brake: le_f32(d, o + 10),
        clutch: d[o + 14],
        gear: d[o + 15] as i8,
        rpm: le_u16(d, o + 16),
        drs: d[o + 18],
        rev_pct: d[o + 19],
        brake_temp: [
            le_u16(d, o + 22),
            le_u16(d, o + 24),
            le_u16(d, o + 26),
            le_u16(d, o + 28),
        ],
        tyre_surf: [d[o + 30], d[o + 31], d[o + 32], d[o + 33]],
        tyre_inner: [d[o + 34], d[o + 35], d[o + 36], d[o + 37]],
        engine_temp,
        pressure: [
            le_f32(d, po),
            le_f32(d, po + 4),
            le_f32(d, po + 8),
            le_f32(d, po + 12),
        ],
    })
}

pub fn car_telemetry(d: &[u8], i: usize) -> Option<CarTelemetry> {
    car_telemetry_for(d, 2024, i)
}

pub fn car_lap(d: &[u8], i: usize) -> Option<CarLap> {
    let o = HEADER_SIZE.checked_add(i.checked_mul(LAP_SIZE)?)?;
    if d.len() < o + LAP_SIZE {
        return None;
    }
    Some(CarLap {
        last_lap_ms: le_u32(d, o),
        cur_lap_ms: le_u32(d, o + 4),
        s1_ms: le_u16(d, o + 8),
        s1_min: d[o + 10],
        s2_ms: le_u16(d, o + 11),
        s2_min: d[o + 13],
        delta_front_ms: le_u16(d, o + 14),
        delta_front_min: d[o + 16],
        delta_leader_ms: le_u16(d, o + 17),
        delta_leader_min: d[o + 19],
        lap_distance: le_f32(d, o + 20),
        total_distance: le_f32(d, o + 24),
        safety_car_delta: le_f32(d, o + 28),
        position: d[o + 32],
        lap_num: d[o + 33],
        pit: d[o + 34],
        num_pit_stops: d[o + 35],
        sector: d[o + 36],
        invalid: d[o + 37],
    })
}

pub fn car_status_for(d: &[u8], format: u16, i: usize) -> Option<CarStatus> {
    let stride = if format >= 2026 { STATUS_SIZE_2026 } else { STATUS_SIZE };
    let o = HEADER_SIZE.checked_add(i.checked_mul(stride)?)?;
    if d.len() < o + stride {
        return None;
    }
    Some(CarStatus {
        traction_control: d[o],
        anti_lock_brakes: d[o + 1],
        fuel_mix: d[o + 2],
        brake_bias: d[o + 3],
        pit_limiter: d[o + 4],
        fuel: le_f32(d, o + 5),
        fuel_capacity: le_f32(d, o + 9),
        fuel_laps: le_f32(d, o + 13),
        max_rpm: le_u16(d, o + 17),
        idle_rpm: le_u16(d, o + 19),
        max_gears: d[o + 21],
        drs_allowed: d[o + 22],
        drs_activation_distance: le_u16(d, o + 23),
        actual_compound: d[o + 25],
        visual_compound: d[o + 26],
        tyre_age: d[o + 27],
        fia_flags: d[o + 28] as i8,
        engine_power_ice: le_f32(d, o + 29),
        engine_power_mguk: le_f32(d, o + 33),
        ers_store_energy: le_f32(d, o + 37),
        ers_mode: d[o + 41],
    })
}

pub fn car_status(d: &[u8], i: usize) -> Option<CarStatus> {
    car_status_for(d, 2024, i)
}

pub fn session(d: &[u8]) -> Option<SessionData> {
    let o = HEADER_SIZE;
    if d.len() < o + 7 {
        return None;
    }
    Some(SessionData {
        total_laps: d[o + 3],
        track_length: le_u16(d, o + 4),
        session_type: d[o + 6],
        safety_car: if d.len() > 153 { d[153] } else { 0 },
    })
}

/// Derives per-car stride from packet length so minor layout growth cannot misalign cars.
pub fn tyre_wear_for(d: &[u8], format: u16, car_idx: usize) -> Option<(usize, [f32; 4])> {
    let n_cars = n_cars_for(format);
    if d.len() < HEADER_SIZE || car_idx >= n_cars {
        return None;
    }
    let stride = (d.len() - HEADER_SIZE) / n_cars;
    if stride < 16 {
        return None;
    }
    let o = HEADER_SIZE + car_idx * stride;
    if d.len() < o + 16 {
        return None;
    }
    Some((
        stride,
        [
            le_f32(d, o),
            le_f32(d, o + 4),
            le_f32(d, o + 8),
            le_f32(d, o + 12),
        ],
    ))
}

pub fn tyre_wear(d: &[u8], car_idx: usize) -> Option<(usize, [f32; 4])> {
    tyre_wear_for(d, 2024, car_idx)
}

pub fn parse_phone_packet(d: &[u8]) -> Option<PhonePacket> {
    match d.len() {
        INPUT_SIZE => {
            if &d[0..4] != MAGIC {
                return None;
            }
            Some(PhonePacket::Wheel {
                typ: d[4],
                seq: le_u16(d, 5),
                ts: le_u32(d, 7),
                steer: le_f32(d, 11),
                thr: le_f32(d, 15),
                brk: le_f32(d, 19),
                btn: le_u32(d, 23),
            })
        }
        PAD_SIZE => {
            if &d[0..4] != MAGIC {
                return None;
            }
            Some(PhonePacket::Pad {
                typ: d[4],
                seq: le_u16(d, 5),
                ts: le_u32(d, 7),
                lx: le_f32(d, 11),
                ly: le_f32(d, 15),
                rx: le_f32(d, 19),
                ry: le_f32(d, 23),
                lt: le_f32(d, 27),
                rt: le_f32(d, 31),
                btn: le_u32(d, 35),
            })
        }
        _ => None,
    }
}

pub fn pack_input(
    magic: &[u8; 4],
    typ: u8,
    seq: u16,
    ts: u32,
    steer: f32,
    thr: f32,
    brk: f32,
    btn: u32,
) -> [u8; INPUT_SIZE] {
    let mut b = [0u8; INPUT_SIZE];
    b[0..4].copy_from_slice(magic);
    b[4] = typ;
    b[5..7].copy_from_slice(&seq.to_le_bytes());
    b[7..11].copy_from_slice(&ts.to_le_bytes());
    b[11..15].copy_from_slice(&steer.to_le_bytes());
    b[15..19].copy_from_slice(&thr.to_le_bytes());
    b[19..23].copy_from_slice(&brk.to_le_bytes());
    b[23..27].copy_from_slice(&btn.to_le_bytes());
    b
}

#[allow(clippy::too_many_arguments)]
pub fn pack_pad(
    magic: &[u8; 4],
    typ: u8,
    seq: u16,
    ts: u32,
    lx: f32,
    ly: f32,
    rx: f32,
    ry: f32,
    lt: f32,
    rt: f32,
    btn: u32,
) -> [u8; PAD_SIZE] {
    let mut b = [0u8; PAD_SIZE];
    b[0..4].copy_from_slice(magic);
    b[4] = typ;
    b[5..7].copy_from_slice(&seq.to_le_bytes());
    b[7..11].copy_from_slice(&ts.to_le_bytes());
    b[11..15].copy_from_slice(&lx.to_le_bytes());
    b[15..19].copy_from_slice(&ly.to_le_bytes());
    b[19..23].copy_from_slice(&rx.to_le_bytes());
    b[23..27].copy_from_slice(&ry.to_le_bytes());
    b[27..31].copy_from_slice(&lt.to_le_bytes());
    b[31..35].copy_from_slice(&rt.to_le_bytes());
    b[35..39].copy_from_slice(&btn.to_le_bytes());
    b
}
