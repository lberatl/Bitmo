<p align="center">
  <img src="android/icons/app-icon.png" alt="Bitmo icon" width="128" height="128" />
</p>

<h1 align="center">Bitmo</h1>

<p align="center">
  Android phone gamepad, F1 racing wheel, and live telemetry dashboard — with a tiny native Rust PC companion for Windows &amp; Linux.
</p>

---

```text
 Phone (Android · Kotlin/Compose)              PC (Windows / Linux)
 ┌──────────────────────────────┐  UDP 20778   ┌─────────────────────────────┐  ViGEm / uinput  ┌──────────────┐
 │ XMB UI · 5 Gamepad layouts   │ ───────────► │ BitmoCompanion (Rust)       │ ───────────────► │ Any Game     │
 │ F1 Wheel + Live Telemetry    │ ◄─────────── │  · virtual Xbox 360 pad     │  ◄── rumble ───  │ (Xbox 360)   │
 │ Phone Rumble / Haptics       │  JSON + FF   │  · watchdog / seq / loss    │                  │              │
 └──────────────────────────────┘              │  · UDP 20777 ◄──────────────┼──────────────────┤ F1 24/25/26  │
                                               └─────────────────────────────┘   UDP telemetry  └──────────────┘
```

*(Direct **Bluetooth HID gamepad** mode is also built in — no PC software required.)*

## Features

- **Cross Media Bar (XMB) Home UI** with unified thin white vector line icons (`android/icons/xmb-icons.json`), animated glossy wave backdrop, and smooth staggered button entrance animations when opening a gamepad layout.
- **5 Gamepad Layouts** (every control draggable & resizable via in-game `≡ › Edit layout`, saved per layout; **Xbox** and **DualSense** cosmetic skins):
  - **Game controller** — dual analog sticks, shoulders/triggers, D-pad, ABXY.
  - **Racing** — single large steering stick + tall analog pedals (`LT` brake, `RT` throttle).
  - **Racing alternative** — large round shoulder buttons on both sides.
  - **Tilt** — phone tilt drives Left Stick X with the left stick completely hidden + tall analog brake/throttle pedals and live centre tilt bar.
  - **Touch camera** — mobile FPS/TPS style: drag anywhere on the empty screen background to steer the Right Stick with a tethered floating anchor (instant direction reversal).
- **F1 Wheel & Telemetry Modes** (*Wheel*, *Wheel + Telemetry*, *Simulator*):
  - Tuned for ~6" phones: tall analog brake/throttle pedals with 25/50/75% launch guide ticks, wide shift paddles (`LB`/`RB` or `L1`/`R1`), dedicated left-thumb **`A / CLUTCH`** (`✕ / CLUTCH`) button for race starts & menus, Xbox/DualSense badge sub-labels on every key, D-pad rotary indicators, and an inline one-tap **`CAL / ZERO`** tilt button.
  - One-tap driving feel presets (**`Easy (6")`** / **`Balanced`** / **`Sharp`**) in both the in-game `≡` menu and *Settings › Tilt Profile*.
  - Live telemetry dashboard: speed (`km/h` or `mph`), gear, RPM bar, 15 shift LEDs, lap & sector times, PC-computed best lap & 10 m live delta, gaps ahead/behind, compound/wear/temps, fuel laps, ERS %, DRS, pit limiter, flags & safety car alerts.
  - Built-in **Simulator** mode to test the dashboard without a PC or game.
- **Game Rumble / Vibration:** forwards Xbox 360 motor rumble from the PC companion (ViGEmBus on Windows, `uinput` `FF_RUMBLE` on Linux) to the phone's vibrator over Wi-Fi, USB tethering, or Bluetooth serial.
- **F1 24 / 25 / 26 UDP Telemetry:** validates format header and exact packet byte sizes — supports both 22-car (`2024` / `2025`) and 24-car (`2026` Season Pack) layouts.
- **Built-in PC Program Share:** serve `BitmoCompanion.exe` directly from your phone to a PC browser (*Network › Get the PC Program*).
- **Backup / Restore:** export or import all settings and custom layouts as JSON via clipboard (*Users › Backup*).

## Connection Modes

| Transport | What you get | Requirements |
|---|---|---|
| **Bluetooth gamepad (HID)** | Works immediately as a generic controller (standard `X/Y` LS, `Rx/Ry` RS, `Z/Rz` triggers). No telemetry or rumble. | Android 9+. Note: if upgrading from an older pairing, forget & re-pair once so the host refreshes the cached HID descriptor. |
| **Wi-Fi / USB cable (tethering)** | True virtual **Xbox 360** pad (XInput on Windows, `xpad`-compatible `uinput` on Linux) + **F1 telemetry** + **game rumble**. Lowest latency. | Run `BitmoCompanion` on the PC. On Windows allow inbound **UDP 20778** (`companion-rs/open-firewall.bat`). |
| **Bluetooth serial (SPP)** | Virtual Xbox 360 pad + F1 telemetry + rumble over a Bluetooth COM port. | `BitmoCompanion --serial COMx` |

## F1 24 / 25 / 26 Telemetry Setup

In the game go to **Settings → Telemetry Settings**:

- **UDP Telemetry:** `On`
- **UDP Broadcast Mode:** `Off`
- **UDP IP Address:** `127.0.0.1`
- **UDP Port:** `20777`
- **UDP Send Rate:** `30Hz` or `60Hz`
- **UDP Format:** `2024`, `2025`, or `2026`

Then open **Wheel › Wheel + Telemetry** in Bitmo while connected via *Wi-Fi or USB cable* (or *Bluetooth serial*).

## Project Structure

```text
.
├── android/                  # Kotlin + Jetpack Compose Android app (minSdk 26, targetSdk 34)
│   ├── app/src/main/java/    # UI, XMB home, layouts, steering processor, HID & UDP links, rumble
│   ├── app/src/test/java/    # JVM unit tests (CoreTest.kt)
│   └── icons/                # Source XMB SVG icon set (xmb-icons.json), generator & app-icon.png
├── companion-rs/             # Native Rust PC companion (Windows ViGEmBus + Linux /dev/uinput)
│   ├── src/                  # protocol, state, server, serial, pad, uinput_pad, main
│   ├── tests/                # Packet/state & end-to-end UDP/serial/rumble tests
│   ├── config.example.json   # Optional wheel button remap example
│   └── open-firewall.bat     # Windows firewall rule helper for UDP 20778
└── .github/workflows/        # CI builds for Android APK, Windows .exe, and Linux AppImage
```

## Build & Test

### Android App

Requires JDK 17 and Android SDK 34.

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
# Output: android/app/build/outputs/apk/debug/app-debug.apk
```

After editing `android/icons/xmb-icons.json`, regenerate `XmbIconData.kt`:

```bash
python3 android/icons/gen_icons.py android/icons/xmb-icons.json android/app/src/main/java/com/bitmo/XmbIconData.kt
```

### PC Companion (Rust — Windows & Linux)

See [companion-rs/README.md](companion-rs/README.md) for full CLI flags, Windows ViGEmBus setup, and Linux `/dev/uinput` udev rules.

```bash
cd companion-rs
cargo test
cargo build --release
```

## Wire Protocol Summary

- **Wheel frame** (phone → PC, 27 bytes LE): `"F1W1" | type u8 (1=HELLO, 2=INPUT, 3=BYE) | seq u16 | phone_ms u32 | steer f32 | throttle f32 | brake f32 | buttons u32`
- **Gamepad frame** (phone → PC, 39 bytes LE): `"F1W1" | 4 | seq u16 | phone_ms u32 | lx ly rx ry lt rt (6×f32, right/up positive) | buttons u32`
- **Telemetry + link reply** (PC → phone, JSON): live telemetry fields plus `link: { ack, echo, hold, loss, gameLive, rumble: [large, small] }`.
- Button bit order in `android/app/src/main/java/com/bitmo/Model.kt` (`object B`, `object G`) matches `companion-rs/src/protocol.rs` (`BUTTONS`, `GAMEPAD_BUTTONS`).
- Safety: 250 ms input timeout neutralises the virtual pad; duplicate/out-of-order sequences and `NaN`/`Inf` floats are dropped; clean neutral + `BYE` on pause/exit.

## Third-Party Assets

- UI font: **Inter** (SIL Open Font License 1.1 — see [LICENSE-Inter-font.txt](LICENSE-Inter-font.txt)).
