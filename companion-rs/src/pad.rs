//! Virtual Xbox 360 gamepad (ViGEmBus on Windows) and dry-run stand-in.

use std::collections::HashMap;
use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::{Arc, Mutex};

/// Rumble the game asked the virtual pad for: large motor in the high byte, small motor in the low byte (0-255 each).
/// The game sets it with XInputSetState and it stays until the game changes it.
#[derive(Clone, Default)]
pub struct Rumble(Arc<AtomicU16>);

impl Rumble {
    pub fn set(&self, large: u8, small: u8) {
        self.0.store(((large as u16) << 8) | small as u16, Ordering::Relaxed);
    }
    pub fn get(&self) -> (u8, u8) {
        let v = self.0.load(Ordering::Relaxed);
        ((v >> 8) as u8, v as u8)
    }
}

use serde_json::Value;

#[cfg(windows)]
use crate::protocol::{BUTTONS, GAMEPAD_BUTTONS};

pub const VIGEM_RELEASE_URL: &str = "https://github.com/nefarius/ViGEmBus/releases/latest";

pub type ButtonMap = HashMap<String, String>;

pub fn default_map() -> ButtonMap {
    let pairs = [
        ("UPSHIFT", "RIGHT_SHOULDER"),
        ("DOWNSHIFT", "LEFT_SHOULDER"),
        ("DRS", "A"),
        ("ERS", "X"),
        ("PIT_LIMITER", "Y"),
        ("RADIO", "B"),
        ("LOOK_L", "RS_LEFT"),
        ("LOOK_R", "RS_RIGHT"),
        ("PAUSE", "START"),
        ("ROTL_CCW", "DPAD_LEFT"),
        ("ROTL_CW", "DPAD_RIGHT"),
        ("ROTR_CCW", "DPAD_DOWN"),
        ("ROTR_CW", "DPAD_UP"),
        ("MULTI", "BACK"),
    ];
    pairs
        .into_iter()
        .map(|(k, v)| (k.to_string(), v.to_string()))
        .collect()
}

pub fn load_map(path: Option<&Path>) -> Result<ButtonMap, String> {
    let mut map = default_map();
    if let Some(p) = path {
        let raw = fs::read_to_string(p)
            .map_err(|e| format!("cannot read config '{}': {e}", p.display()))?;
        let parsed: Value = serde_json::from_str(&raw)
            .map_err(|e| format!("invalid JSON in config '{}': {e}", p.display()))?;
        if let Some(buttons) = parsed.get("buttons").and_then(Value::as_object) {
            for (k, v) in buttons {
                if let Some(target) = v.as_str() {
                    map.insert(k.clone(), target.to_string());
                }
            }
        }
    }
    Ok(map)
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Last {
    Wheel(f32, f32, f32, u32),
    Pad(f32, f32, f32, f32, f32, f32, u32),
}

impl Default for Last {
    fn default() -> Self {
        Self::Wheel(0.0, 0.0, 0.0, 0)
    }
}

pub trait Pad: Send {
    fn set(&mut self, steer: f32, thr: f32, brk: f32, mask: u32);
    #[allow(clippy::too_many_arguments)]
    fn set_pad(&mut self, lx: f32, ly: f32, rx: f32, ry: f32, lt: f32, rt: f32, mask: u32);
    fn neutral(&mut self);
    fn close(&mut self) {
        self.neutral();
    }
    fn last_state(&self) -> Option<Last> {
        None
    }
    /// Where the game's rumble requests land (the dry-run pad keeps one too, so tests can drive it).
    fn rumble(&self) -> Rumble;
}

/// Dry-run pad: records the most recent state in thread-safe storage and touches no driver.
#[derive(Clone)]
pub struct NullPad {
    pub map: ButtonMap,
    last: Arc<Mutex<Last>>,
    rumble: Rumble,
}

impl NullPad {
    pub fn new(map: ButtonMap) -> Self {
        Self {
            map,
            last: Arc::new(Mutex::new(Last::default())),
            rumble: Rumble::default(),
        }
    }

    pub fn last(&self) -> Last {
        *self.last.lock().unwrap()
    }

    pub fn shared_last(&self) -> Arc<Mutex<Last>> {
        Arc::clone(&self.last)
    }
}

impl Pad for NullPad {
    fn set(&mut self, steer: f32, thr: f32, brk: f32, mask: u32) {
        *self.last.lock().unwrap() = Last::Wheel(steer, thr, brk, mask);
    }

    fn set_pad(&mut self, lx: f32, ly: f32, rx: f32, ry: f32, lt: f32, rt: f32, mask: u32) {
        *self.last.lock().unwrap() = Last::Pad(lx, ly, rx, ry, lt, rt, mask);
    }

    fn neutral(&mut self) {
        *self.last.lock().unwrap() = Last::Wheel(0.0, 0.0, 0.0, 0);
    }

    fn close(&mut self) {}

    fn last_state(&self) -> Option<Last> {
        Some(self.last())
    }

    fn rumble(&self) -> Rumble {
        self.rumble.clone()
    }
}

#[derive(Debug, Clone)]
pub enum PadInitError {
    VigemMissing(String),
    UinputUnavailable(String),
    UnsupportedPlatform,
}

impl std::fmt::Display for PadInitError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::VigemMissing(detail) => write!(
                f,
                "ViGEmBus sürücüsü gerekli (tek seferlik kurulum): {VIGEM_RELEASE_URL} ({detail})"
            ),
            Self::UinputUnavailable(detail) => write!(
                f,
                "Linux sanal gamepad (/dev/uinput) açılamadı: {detail}"
            ),
            Self::UnsupportedPlatform => write!(
                f,
                "Virtual Xbox 360 pad is only supported on Windows (ViGEmBus) and Linux (/dev/uinput); run with --dry-run."
            ),
        }
    }
}

impl std::error::Error for PadInitError {}

#[cfg(windows)]
pub struct XPad {
    map: ButtonMap,
    target: vigem_client::Xbox360Wired<vigem_client::Client>,
    rumble: Rumble,
}

#[cfg(windows)]
impl XPad {
    pub fn new(map: ButtonMap) -> Result<Self, PadInitError> {
        let client = vigem_client::Client::connect()
            .map_err(|e| PadInitError::VigemMissing(e.to_string()))?;
        let mut target =
            vigem_client::Xbox360Wired::new(client, vigem_client::TargetId::XBOX360_WIRED);
        target
            .plugin()
            .map_err(|e| PadInitError::VigemMissing(e.to_string()))?;
        target
            .wait_ready()
            .map_err(|e| PadInitError::VigemMissing(e.to_string()))?;
        let rumble = Rumble::default();
        // The driver hands every XInputSetState from the game to this thread; it ends when the target is dropped.
        // Without it the pad still works, just without vibration.
        match target.request_notification() {
            Ok(req) => {
                let sink = rumble.clone();
                req.spawn_thread(move |_, n| sink.set(n.large_motor, n.small_motor));
            }
            Err(e) => eprintln!("[pad] vibration unavailable: {e}"),
        }
        Ok(Self { map, target, rumble })
    }

    fn button_bit(name: &str) -> u16 {
        use vigem_client::XButtons;
        match name {
            "A" => XButtons::A,
            "B" => XButtons::B,
            "X" => XButtons::X,
            "Y" => XButtons::Y,
            "LEFT_SHOULDER" => XButtons::LB,
            "RIGHT_SHOULDER" => XButtons::RB,
            "LEFT_THUMB" => XButtons::LTHUMB,
            "RIGHT_THUMB" => XButtons::RTHUMB,
            "START" => XButtons::START,
            "BACK" => XButtons::BACK,
            "GUIDE" => XButtons::GUIDE,
            "DPAD_UP" => XButtons::UP,
            "DPAD_DOWN" => XButtons::DOWN,
            "DPAD_LEFT" => XButtons::LEFT,
            "DPAD_RIGHT" => XButtons::RIGHT,
            _ => 0,
        }
    }

    #[inline]
    fn axis_i16(v: f32) -> i16 {
        (v.clamp(-1.0, 1.0) * 32767.0).round() as i16
    }

    #[inline]
    fn trigger_u8(v: f32) -> u8 {
        (v.clamp(0.0, 1.0) * 255.0).round() as u8
    }

    fn update_state(&mut self, buttons_raw: u16, lx: f32, ly: f32, rx: f32, ry: f32, lt: f32, rt: f32) {
        let gp = vigem_client::XGamepad {
            buttons: vigem_client::XButtons { raw: buttons_raw },
            left_trigger: Self::trigger_u8(lt),
            right_trigger: Self::trigger_u8(rt),
            thumb_lx: Self::axis_i16(lx),
            thumb_ly: Self::axis_i16(ly),
            thumb_rx: Self::axis_i16(rx),
            thumb_ry: Self::axis_i16(ry),
        };
        let _ = self.target.update(&gp);
    }
}

#[cfg(windows)]
impl Pad for XPad {
    fn set(&mut self, steer: f32, thr: f32, brk: f32, mask: u32) {
        let mut rs = 0.0_f32;
        let mut raw_buttons = 0_u16;
        for (i, name) in BUTTONS.iter().enumerate() {
            if (mask >> i) & 1 != 0 {
                if let Some(tgt) = self.map.get(*name) {
                    match tgt.as_str() {
                        "RS_LEFT" => rs -= 1.0,
                        "RS_RIGHT" => rs += 1.0,
                        other => raw_buttons |= Self::button_bit(other),
                    }
                }
            }
        }
        self.update_state(raw_buttons, steer, 0.0, rs.clamp(-1.0, 1.0), 0.0, brk, thr);
    }

    fn set_pad(&mut self, lx: f32, ly: f32, rx: f32, ry: f32, lt: f32, rt: f32, mask: u32) {
        let mut raw_buttons = 0_u16;
        for (i, name) in GAMEPAD_BUTTONS.iter().enumerate() {
            if (mask >> i) & 1 != 0 {
                raw_buttons |= Self::button_bit(name);
            }
        }
        self.update_state(raw_buttons, lx, ly, rx, ry, lt, rt);
    }

    fn neutral(&mut self) {
        self.set(0.0, 0.0, 0.0, 0);
    }

    fn rumble(&self) -> Rumble {
        self.rumble.clone()
    }
}

#[cfg(windows)]
impl Drop for XPad {
    fn drop(&mut self) {
        self.neutral();
    }
}

pub fn make_pad(
    dry_run: bool,
    map: ButtonMap,
) -> Result<(Box<dyn Pad>, Option<Arc<Mutex<Last>>>), PadInitError> {
    if dry_run {
        let pad = NullPad::new(map);
        let handle = pad.shared_last();
        return Ok((Box::new(pad), Some(handle)));
    }
    #[cfg(windows)]
    {
        let pad = XPad::new(map)?;
        Ok((Box::new(pad), None))
    }
    #[cfg(target_os = "linux")]
    {
        let pad = crate::uinput_pad::LinuxPad::new(map)?;
        Ok((Box::new(pad), None))
    }
    #[cfg(not(any(windows, target_os = "linux")))]
    {
        let _ = map;
        Err(PadInitError::UnsupportedPlatform)
    }
}
