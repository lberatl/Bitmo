//! Linux virtual Xbox 360 gamepad via `/dev/uinput`, including `FF_RUMBLE` vibration forwarding.
//!
//! Mimics the kernel `xpad` driver (`Microsoft X-Box 360 pad`, USB `045e:028e`) so Steam, Proton,
//! SDL2, browsers and native Linux games recognize it out of the box with standard Xbox bindings.

use std::collections::HashMap;
use std::ffi::CString;
use std::io;
use std::mem::{size_of, zeroed};
use std::os::unix::io::RawFd;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::pad::{ButtonMap, Pad, PadInitError, Rumble};
use crate::protocol::{BUTTONS, GAMEPAD_BUTTONS};

// ---- Linux <linux/input.h> and <linux/uinput.h> constants (x86_64 / aarch64 ABI) ----

const BUS_USB: u16 = 0x0003;
const XBOX360_VENDOR: u16 = 0x045e;
const XBOX360_PRODUCT: u16 = 0x028e;
const XBOX360_VERSION: u16 = 0x0114;
const FF_EFFECTS_MAX: u32 = 16;

const EV_SYN: u16 = 0x00;
const EV_KEY: u16 = 0x01;
const EV_ABS: u16 = 0x03;
const EV_FF: u16 = 0x15;
const EV_UINPUT: u16 = 0x0101;

const SYN_REPORT: u16 = 0x00;

const UI_FF_UPLOAD: u16 = 1;
const UI_FF_ERASE: u16 = 2;

const FF_RUMBLE: u16 = 0x50;
const FF_GAIN: u16 = 0x60;

const BTN_A: u16 = 0x130;
const BTN_B: u16 = 0x131;
const BTN_X: u16 = 0x133;
const BTN_Y: u16 = 0x134;
const BTN_TL: u16 = 0x136;
const BTN_TR: u16 = 0x137;
const BTN_SELECT: u16 = 0x13a;
const BTN_START: u16 = 0x13b;
const BTN_MODE: u16 = 0x13c;
const BTN_THUMBL: u16 = 0x13d;
const BTN_THUMBR: u16 = 0x13e;

const ABS_X: u16 = 0x00;
const ABS_Y: u16 = 0x01;
const ABS_Z: u16 = 0x02;
const ABS_RX: u16 = 0x03;
const ABS_RY: u16 = 0x04;
const ABS_RZ: u16 = 0x05;
const ABS_HAT0X: u16 = 0x10;
const ABS_HAT0Y: u16 = 0x11;

const ALL_BUTTONS: [u16; 11] = [
    BTN_A, BTN_B, BTN_X, BTN_Y, BTN_TL, BTN_TR, BTN_SELECT, BTN_START, BTN_MODE, BTN_THUMBL,
    BTN_THUMBR,
];

const UI_DEV_CREATE: libc::Ioctl = 0x5501u32 as libc::Ioctl;
const UI_DEV_DESTROY: libc::Ioctl = 0x5502u32 as libc::Ioctl;
const UI_DEV_SETUP: libc::Ioctl = 0x405c_5503u32 as libc::Ioctl;
const UI_ABS_SETUP: libc::Ioctl = 0x401c_5504u32 as libc::Ioctl;
const UI_SET_EVBIT: libc::Ioctl = 0x4004_5564u32 as libc::Ioctl;
const UI_SET_KEYBIT: libc::Ioctl = 0x4004_5565u32 as libc::Ioctl;
const UI_SET_ABSBIT: libc::Ioctl = 0x4004_5567u32 as libc::Ioctl;
const UI_SET_FFBIT: libc::Ioctl = 0x4004_556bu32 as libc::Ioctl;
const UI_BEGIN_FF_UPLOAD: libc::Ioctl = 0xc068_55c8u32 as libc::Ioctl;
const UI_END_FF_UPLOAD: libc::Ioctl = 0x4068_55c9u32 as libc::Ioctl;
const UI_BEGIN_FF_ERASE: libc::Ioctl = 0xc00c_55cau32 as libc::Ioctl;
const UI_END_FF_ERASE: libc::Ioctl = 0x400c_55cbu32 as libc::Ioctl;

#[repr(C)]
#[derive(Clone, Copy)]
struct InputId {
    bustype: u16,
    vendor: u16,
    product: u16,
    version: u16,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct UinputSetup {
    id: InputId,
    name: [u8; 80],
    ff_effects_max: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct InputAbsInfo {
    value: i32,
    minimum: i32,
    maximum: i32,
    fuzz: i32,
    flat: i32,
    resolution: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct UinputAbsSetup {
    code: u16,
    _pad: u16,
    absinfo: InputAbsInfo,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct InputEvent {
    tv_sec: libc::time_t,
    tv_usec: libc::suseconds_t,
    type_: u16,
    code: u16,
    value: i32,
}

#[cfg(target_pointer_width = "64")]
#[repr(C, align(8))]
#[derive(Clone, Copy)]
struct FfEffect {
    type_: u16,
    id: i16,
    direction: u16,
    trigger_button: u16,
    trigger_interval: u16,
    replay_length: u16,
    replay_delay: u16,
    _pad: u16,
    u: [u8; 32],
}

#[cfg(target_pointer_width = "64")]
#[repr(C)]
#[derive(Clone, Copy)]
struct UinputFfUpload {
    request_id: u32,
    retval: i32,
    effect: FfEffect,
    old: FfEffect,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct UinputFfErase {
    request_id: u32,
    retval: i32,
    effect_id: u32,
}

#[cfg(target_pointer_width = "64")]
const _: () = {
    assert!(size_of::<UinputSetup>() == 92);
    assert!(size_of::<UinputAbsSetup>() == 28);
    assert!(size_of::<InputEvent>() == 24);
    assert!(size_of::<FfEffect>() == 48);
    assert!(size_of::<UinputFfUpload>() == 104);
    assert!(size_of::<UinputFfErase>() == 12);
};

fn ev(type_: u16, code: u16, value: i32) -> InputEvent {
    InputEvent {
        tv_sec: 0,
        tv_usec: 0,
        type_,
        code,
        value,
    }
}

fn ioctl_val(fd: RawFd, req: libc::Ioctl, val: libc::c_ulong) -> io::Result<()> {
    let rc = unsafe { libc::ioctl(fd, req, val) };
    if rc < 0 {
        Err(io::Error::last_os_error())
    } else {
        Ok(())
    }
}

fn ioctl_ptr<T>(fd: RawFd, req: libc::Ioctl, ptr: *mut T) -> io::Result<()> {
    let rc = unsafe { libc::ioctl(fd, req, ptr) };
    if rc < 0 {
        Err(io::Error::last_os_error())
    } else {
        Ok(())
    }
}

fn setup_abs(fd: RawFd, code: u16, min: i32, max: i32, fuzz: i32, flat: i32) -> io::Result<()> {
    ioctl_val(fd, UI_SET_ABSBIT, code as libc::c_ulong)?;
    let mut s = UinputAbsSetup {
        code,
        _pad: 0,
        absinfo: InputAbsInfo {
            value: 0,
            minimum: min,
            maximum: max,
            fuzz,
            flat,
            resolution: 0,
        },
    };
    ioctl_ptr(fd, UI_ABS_SETUP, &mut s)
}

#[inline]
pub(crate) fn axis_i32(v: f32) -> i32 {
    (v.clamp(-1.0, 1.0) * 32767.0).round() as i32
}

#[inline]
pub(crate) fn trigger_i32(v: f32) -> i32 {
    (v.clamp(0.0, 1.0) * 255.0).round() as i32
}

#[inline]
pub(crate) fn hat_axis(neg: bool, pos: bool) -> i32 {
    (pos as i32) - (neg as i32)
}

fn button_code(name: &str) -> Option<u16> {
    match name {
        "A" => Some(BTN_A),
        "B" => Some(BTN_B),
        "X" => Some(BTN_X),
        "Y" => Some(BTN_Y),
        "LEFT_SHOULDER" => Some(BTN_TL),
        "RIGHT_SHOULDER" => Some(BTN_TR),
        "LEFT_THUMB" => Some(BTN_THUMBL),
        "RIGHT_THUMB" => Some(BTN_THUMBR),
        "START" => Some(BTN_START),
        "BACK" => Some(BTN_SELECT),
        "GUIDE" => Some(BTN_MODE),
        _ => None,
    }
}

/// Tracks uploaded Linux `FF_RUMBLE` effects, active playback windows, and master `FF_GAIN`.
#[derive(Default)]
struct RumbleTracker {
    effects: HashMap<i16, (u16, u16, u16)>, // id -> (strong, weak, length_ms)
    playing: HashMap<i16, Option<Instant>>, // id -> optional expiry time
    gain: u32,                              // 0..=0xFFFF
}

impl RumbleTracker {
    fn new() -> Self {
        Self {
            effects: HashMap::new(),
            playing: HashMap::new(),
            gain: 0xFFFF,
        }
    }

    fn upload(&mut self, id: i16, strong: u16, weak: u16, length_ms: u16) {
        self.effects.insert(id, (strong, weak, length_ms));
    }

    fn erase(&mut self, id: i16) {
        self.effects.remove(&id);
        self.playing.remove(&id);
    }

    fn set_play(&mut self, id: i16, count: i32, now: Instant) {
        if count <= 0 {
            self.playing.remove(&id);
            return;
        }
        let expiry = self.effects.get(&id).and_then(|&(_, _, len_ms)| {
            if len_ms == 0 {
                None
            } else {
                let total_ms = (len_ms as u64).saturating_mul(count as u64).min(60_000);
                Some(now + Duration::from_millis(total_ms))
            }
        });
        self.playing.insert(id, expiry);
    }

    fn set_gain(&mut self, gain: i32) {
        self.gain = gain.clamp(0, 0xFFFF) as u32;
    }

    fn expire(&mut self, now: Instant) -> bool {
        let before = self.playing.len();
        self.playing.retain(|_, exp| exp.map_or(true, |t| now < t));
        self.playing.len() != before
    }

    fn motors_u8(&self) -> (u8, u8) {
        let mut strong = 0u32;
        let mut weak = 0u32;
        for id in self.playing.keys() {
            if let Some(&(s, w, _)) = self.effects.get(id) {
                strong = strong.max(s as u32);
                weak = weak.max(w as u32);
            }
        }
        let scale = |m: u32| -> u8 { (((m * self.gain) / 0xFFFF) >> 8).min(255) as u8 };
        (scale(strong), scale(weak))
    }
}

#[cfg(target_pointer_width = "64")]
fn spawn_ff_thread(fd: RawFd, stop: Arc<AtomicBool>, rumble: Rumble) -> JoinHandle<()> {
    thread::spawn(move || {
        let mut tracker = RumbleTracker::new();
        let mut pfd = libc::pollfd {
            fd,
            events: libc::POLLIN,
            revents: 0,
        };
        let mut ev_buf: [InputEvent; 16] = unsafe { zeroed() };
        let ev_size = size_of::<InputEvent>();

        while !stop.load(Ordering::Relaxed) {
            let rc = unsafe { libc::poll(&mut pfd, 1, 50) };
            let now = Instant::now();
            let mut dirty = tracker.expire(now);

            if rc > 0 && (pfd.revents & libc::POLLIN) != 0 {
                loop {
                    let n = unsafe {
                        libc::read(
                            fd,
                            ev_buf.as_mut_ptr() as *mut libc::c_void,
                            ev_buf.len() * ev_size,
                        )
                    };
                    if n <= 0 {
                        break;
                    }
                    let count = (n as usize) / ev_size;
                    for e in &ev_buf[..count] {
                        match (e.type_, e.code) {
                            (EV_UINPUT, UI_FF_UPLOAD) => {
                                let mut up: UinputFfUpload = unsafe { zeroed() };
                                up.request_id = e.value as u32;
                                if ioctl_ptr(fd, UI_BEGIN_FF_UPLOAD, &mut up).is_ok() {
                                    if up.effect.type_ == FF_RUMBLE {
                                        let strong =
                                            u16::from_ne_bytes([up.effect.u[0], up.effect.u[1]]);
                                        let weak =
                                            u16::from_ne_bytes([up.effect.u[2], up.effect.u[3]]);
                                        tracker.upload(
                                            up.effect.id,
                                            strong,
                                            weak,
                                            up.effect.replay_length,
                                        );
                                        dirty = true;
                                    }
                                    up.retval = 0;
                                    let _ = ioctl_ptr(fd, UI_END_FF_UPLOAD, &mut up);
                                }
                            }
                            (EV_UINPUT, UI_FF_ERASE) => {
                                let mut er: UinputFfErase = unsafe { zeroed() };
                                er.request_id = e.value as u32;
                                if ioctl_ptr(fd, UI_BEGIN_FF_ERASE, &mut er).is_ok() {
                                    tracker.erase(er.effect_id as i16);
                                    dirty = true;
                                    er.retval = 0;
                                    let _ = ioctl_ptr(fd, UI_END_FF_ERASE, &mut er);
                                }
                            }
                            (EV_FF, FF_GAIN) => {
                                tracker.set_gain(e.value);
                                dirty = true;
                            }
                            (EV_FF, effect_id) => {
                                tracker.set_play(effect_id as i16, e.value, Instant::now());
                                dirty = true;
                            }
                            _ => {}
                        }
                    }
                }
            } else if rc > 0 && (pfd.revents & (libc::POLLERR | libc::POLLHUP | libc::POLLNVAL)) != 0
            {
                break;
            }

            if dirty {
                let (l, s) = tracker.motors_u8();
                rumble.set(l, s);
            }
        }
        rumble.set(0, 0);
    })
}

pub struct LinuxPad {
    map: ButtonMap,
    fd: RawFd,
    rumble: Rumble,
    ff_stop: Arc<AtomicBool>,
    ff_thread: Option<JoinHandle<()>>,
    prev_buttons: u16,
    prev_axes: [i32; 8], // X, Y, Z, RX, RY, RZ, HAT0X, HAT0Y
}

impl LinuxPad {
    pub fn new(map: ButtonMap) -> Result<Self, PadInitError> {
        let path = CString::new("/dev/uinput").unwrap();
        let fd = unsafe { libc::open(path.as_ptr(), libc::O_RDWR | libc::O_NONBLOCK) };
        if fd < 0 {
            let err = io::Error::last_os_error();
            return Err(PadInitError::UinputUnavailable(format!(
                "cannot open /dev/uinput: {err}"
            )));
        }

        let init = (|| -> io::Result<bool> {
            ioctl_val(fd, UI_SET_EVBIT, EV_KEY as libc::c_ulong)?;
            for code in ALL_BUTTONS {
                ioctl_val(fd, UI_SET_KEYBIT, code as libc::c_ulong)?;
            }

            ioctl_val(fd, UI_SET_EVBIT, EV_ABS as libc::c_ulong)?;
            setup_abs(fd, ABS_X, -32768, 32767, 16, 128)?;
            setup_abs(fd, ABS_Y, -32768, 32767, 16, 128)?;
            setup_abs(fd, ABS_RX, -32768, 32767, 16, 128)?;
            setup_abs(fd, ABS_RY, -32768, 32767, 16, 128)?;
            setup_abs(fd, ABS_Z, 0, 255, 0, 0)?;
            setup_abs(fd, ABS_RZ, 0, 255, 0, 0)?;
            setup_abs(fd, ABS_HAT0X, -1, 1, 0, 0)?;
            setup_abs(fd, ABS_HAT0Y, -1, 1, 0, 0)?;

            // Enable force feedback (rumble) on 64-bit Linux where ABI is statically verified.
            let ff_ok = if cfg!(target_pointer_width = "64") {
                ioctl_val(fd, UI_SET_EVBIT, EV_FF as libc::c_ulong)
                    .and_then(|_| ioctl_val(fd, UI_SET_FFBIT, FF_RUMBLE as libc::c_ulong))
                    .and_then(|_| ioctl_val(fd, UI_SET_FFBIT, FF_GAIN as libc::c_ulong))
                    .is_ok()
            } else {
                false
            };

            let mut setup: UinputSetup = unsafe { zeroed() };
            setup.id = InputId {
                bustype: BUS_USB,
                vendor: XBOX360_VENDOR,
                product: XBOX360_PRODUCT,
                version: XBOX360_VERSION,
            };
            let dev_name = b"Microsoft X-Box 360 pad";
            setup.name[..dev_name.len()].copy_from_slice(dev_name);
            setup.ff_effects_max = if ff_ok { FF_EFFECTS_MAX } else { 0 };
            ioctl_ptr(fd, UI_DEV_SETUP, &mut setup)?;
            ioctl_val(fd, UI_DEV_CREATE, 0)?;
            Ok(ff_ok)
        })();

        let ff_ok = match init {
            Ok(ok) => ok,
            Err(err) => {
                unsafe {
                    libc::close(fd);
                }
                return Err(PadInitError::UinputUnavailable(format!(
                    "failed to configure uinput Xbox 360 device: {err}"
                )));
            }
        };

        let rumble = Rumble::default();
        let ff_stop = Arc::new(AtomicBool::new(false));
        let ff_thread = if ff_ok {
            #[cfg(target_pointer_width = "64")]
            {
                Some(spawn_ff_thread(fd, Arc::clone(&ff_stop), rumble.clone()))
            }
            #[cfg(not(target_pointer_width = "64"))]
            {
                None
            }
        } else {
            eprintln!("[pad] uinput vibration (FF_RUMBLE) unavailable; continuing without rumble");
            None
        };

        Ok(Self {
            map,
            fd,
            rumble,
            ff_stop,
            ff_thread,
            prev_buttons: 0,
            prev_axes: [0; 8],
        })
    }

    #[allow(clippy::too_many_arguments)]
    fn emit_state(
        &mut self,
        buttons_mask: u16,
        lx: f32,
        ly: f32,
        rx: f32,
        ry: f32,
        lt: f32,
        rt: f32,
        hat_x: i32,
        hat_y: i32,
    ) {
        let mut batch = Vec::with_capacity(ALL_BUTTONS.len() + 9);
        for (i, &code) in ALL_BUTTONS.iter().enumerate() {
            let bit = 1u16 << i;
            let now = (buttons_mask & bit) != 0;
            let was = (self.prev_buttons & bit) != 0;
            if now != was {
                batch.push(ev(EV_KEY, code, now as i32));
            }
        }
        // Linux xpad Y axes are down-positive; Bitmo wire format is up-positive.
        let axes = [
            axis_i32(lx),
            axis_i32(-ly),
            trigger_i32(lt),
            axis_i32(rx),
            axis_i32(-ry),
            trigger_i32(rt),
            hat_x,
            hat_y,
        ];
        const AXIS_CODES: [u16; 8] = [
            ABS_X, ABS_Y, ABS_Z, ABS_RX, ABS_RY, ABS_RZ, ABS_HAT0X, ABS_HAT0Y,
        ];
        for (i, &code) in AXIS_CODES.iter().enumerate() {
            if axes[i] != self.prev_axes[i] {
                batch.push(ev(EV_ABS, code, axes[i]));
            }
        }
        if batch.is_empty() {
            return;
        }
        batch.push(ev(EV_SYN, SYN_REPORT, 0));
        self.prev_buttons = buttons_mask;
        self.prev_axes = axes;

        let bytes_ptr = batch.as_ptr() as *const libc::c_void;
        let bytes_len = batch.len() * size_of::<InputEvent>();
        unsafe {
            let _ = libc::write(self.fd, bytes_ptr, bytes_len);
        }
    }

    fn button_bit_idx(code: u16) -> u16 {
        ALL_BUTTONS
            .iter()
            .position(|&c| c == code)
            .map(|i| 1u16 << i)
            .unwrap_or(0)
    }
}

impl Pad for LinuxPad {
    fn set(&mut self, steer: f32, thr: f32, brk: f32, mask: u32) {
        let mut rs = 0.0_f32;
        let mut btns = 0u16;
        let (mut up, mut down, mut left, mut right) = (false, false, false, false);
        for (i, name) in BUTTONS.iter().enumerate() {
            if (mask >> i) & 1 != 0 {
                if let Some(tgt) = self.map.get(*name) {
                    match tgt.as_str() {
                        "RS_LEFT" => rs -= 1.0,
                        "RS_RIGHT" => rs += 1.0,
                        "DPAD_UP" => up = true,
                        "DPAD_DOWN" => down = true,
                        "DPAD_LEFT" => left = true,
                        "DPAD_RIGHT" => right = true,
                        other => {
                            if let Some(code) = button_code(other) {
                                btns |= Self::button_bit_idx(code);
                            }
                        }
                    }
                }
            }
        }
        self.emit_state(
            btns,
            steer,
            0.0,
            rs.clamp(-1.0, 1.0),
            0.0,
            brk,
            thr,
            hat_axis(left, right),
            hat_axis(up, down),
        );
    }

    fn set_pad(&mut self, lx: f32, ly: f32, rx: f32, ry: f32, lt: f32, rt: f32, mask: u32) {
        let mut btns = 0u16;
        let (mut up, mut down, mut left, mut right) = (false, false, false, false);
        for (i, name) in GAMEPAD_BUTTONS.iter().enumerate() {
            if (mask >> i) & 1 != 0 {
                match *name {
                    "DPAD_UP" => up = true,
                    "DPAD_DOWN" => down = true,
                    "DPAD_LEFT" => left = true,
                    "DPAD_RIGHT" => right = true,
                    other => {
                        if let Some(code) = button_code(other) {
                            btns |= Self::button_bit_idx(code);
                        }
                    }
                }
            }
        }
        self.emit_state(
            btns,
            lx,
            ly,
            rx,
            ry,
            lt,
            rt,
            hat_axis(left, right),
            hat_axis(up, down),
        );
    }

    fn neutral(&mut self) {
        self.emit_state(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0, 0);
    }

    fn rumble(&self) -> Rumble {
        self.rumble.clone()
    }
}

impl Drop for LinuxPad {
    fn drop(&mut self) {
        self.neutral();
        self.ff_stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.ff_thread.take() {
            let _ = h.join();
        }
        unsafe {
            let _ = libc::ioctl(self.fd, UI_DEV_DESTROY);
            libc::close(self.fd);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_axis_trigger_and_hat_scaling() {
        assert_eq!(axis_i32(0.0), 0);
        assert_eq!(axis_i32(1.0), 32767);
        assert_eq!(axis_i32(-1.0), -32767);
        assert_eq!(axis_i32(2.5), 32767);
        assert_eq!(trigger_i32(0.0), 0);
        assert_eq!(trigger_i32(0.5), 128);
        assert_eq!(trigger_i32(1.0), 255);
        assert_eq!(hat_axis(true, false), -1);
        assert_eq!(hat_axis(false, true), 1);
        assert_eq!(hat_axis(false, false), 0);
        assert_eq!(hat_axis(true, true), 0);
    }

    #[test]
    fn test_rumble_tracker_upload_play_gain_and_expire() {
        let mut t = RumbleTracker::new();
        let t0 = Instant::now();
        t.upload(1, 0xFFFF, 0x8000, 120);
        assert_eq!(t.motors_u8(), (0, 0));

        t.set_play(1, 1, t0);
        assert_eq!(t.motors_u8(), (255, 128));

        // Live re-upload while playing updates magnitudes immediately
        t.upload(1, 0x4000, 0x2000, 120);
        assert_eq!(t.motors_u8(), (64, 32));

        // Half master gain scales both motors
        t.set_gain(0x8000);
        assert_eq!(t.motors_u8(), (32, 16));

        // Expires after replay_length
        assert!(!t.expire(t0 + Duration::from_millis(50)));
        assert!(t.expire(t0 + Duration::from_millis(150)));
        assert_eq!(t.motors_u8(), (0, 0));

        // Infinite effect (length_ms == 0) stays active until stopped or erased
        t.set_gain(0xFFFF);
        t.upload(2, 0xC800, 0x2800, 0);
        t.set_play(2, 1, t0);
        assert!(!t.expire(t0 + Duration::from_secs(30)));
        assert_eq!(t.motors_u8(), (200, 40));
        t.erase(2);
        assert_eq!(t.motors_u8(), (0, 0));
    }
}
