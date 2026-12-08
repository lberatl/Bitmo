# BitmoCompanion (Rust)

Lightweight cross-platform PC companion for **Bitmo**, written in pure Rust using only `std::thread` and `std::net` (no async runtime).

- **Tiny single binary:** ~750 KB stripped + LTO on Linux (~1.3 MB as AppImage), < 3 MB on Windows
- **Minimal memory footprint:** < 8 MB working set
- **Virtual Xbox 360 gamepad:**
  - **Windows:** XInput Xbox 360 controller via **ViGEmBus** (`vigem-client`) + rumble notifications
  - **Linux:** Kernel `xpad`-compatible Xbox 360 pad (`Microsoft X-Box 360 pad`, `045e:028e:0114`) via **`/dev/uinput`** + `EV_FF` / `FF_RUMBLE` + `FF_GAIN` vibration forwarding
- **Telemetry in:** F1 **24 / 25 / 26** UDP packets (port `20777` by default) validated by format header and exact packet size (22 cars for `2024`/`2025`, 24 cars for `2026`), plus PC-side best lap & 10 m live delta calculation
- **Control in / JSON telemetry out:** Wi-Fi or USB tethering UDP (`20778` by default), or Bluetooth SPP outgoing serial port (`--serial`)
- **Safety:** 250 ms input watchdog neutralises all sticks/triggers/buttons; sequence wrap handling drops duplicates and out-of-order packets; `NaN`/`Inf` rejection; clean neutralisation on `BYE` and `Ctrl+C` (`SIGINT`/`SIGTERM`)

## Platform Setup

### Windows — ViGEmBus Driver (one-time)

1. Download the official installer (`ViGEmBus_1.22.0_x64_x86_arm64.exe`) from <https://github.com/nefarius/ViGEmBus/releases/latest> and install once.
2. Run `open-firewall.bat` once as administrator to allow inbound **UDP 20778** (especially important for USB tethering, which Windows classifies as a *Public* network).
3. If `BitmoCompanion.exe` is started without ViGEmBus installed, it prints a setup prompt and offers to open the release page.

### Linux — `/dev/uinput`

On most modern desktop distros (Arch, Fedora, Ubuntu with Steam installed) `/dev/uinput` works immediately without `sudo`. If you get a permission error:

```bash
# Temporary (until reboot)
sudo modprobe uinput && sudo chmod 0666 /dev/uinput

# Permanent udev rule
echo 'KERNEL=="uinput", MODE="0660", GROUP="input", TAG+="uaccess"' | sudo tee /etc/udev/rules.d/99-bitmo-uinput.rules
sudo udevadm control --reload-rules && sudo udevadm trigger
```

To run without creating a virtual gamepad on any platform, pass `--dry-run`.

## Build & Test

```bash
cd companion-rs
cargo test
cargo build --release
```

## Usage

```bash
# Normal mode (virtual Xbox 360 pad + UDP telemetry/control + rumble)
./BitmoCompanion

# Dry-run mode (no virtual gamepad driver required)
./BitmoCompanion --dry-run

# Bluetooth RFCOMM serial port + custom wheel button map
./BitmoCompanion --serial COM5 --config config.example.json

# Record live game snapshots or replay a recorded session
./BitmoCompanion --record session.jsonl
./BitmoCompanion --dry-run --replay session.jsonl
```

On startup it prints the listening UDP ports and local IPv4 addresses to enter in the Bitmo Android app (or discover automatically via **Find PC**).

## CLI Flags

| Flag | Default | Description |
|---|---|---|
| `--bind <ADDR>` | `0.0.0.0` | Local IP address to bind UDP sockets to |
| `--game-port <PORT>` | `20777` | UDP port receiving F1 24/25/26 telemetry from the game |
| `--control-port <PORT>` | `20778` | UDP port the phone sends inputs to and receives JSON telemetry from |
| `--rate <HZ>` | `30` | Telemetry snapshot updates per second sent to the phone |
| `--serial <PORT>` | *(none)* | Bluetooth outgoing serial port (e.g. `COM5` or `/dev/rfcomm0`), retries every 2 s |
| `--config <PATH>` | *(none)* | JSON file overriding wheel button mappings (`{"buttons": {...}}`) |
| `--dry-run` | `false` | Do not create a virtual Xbox 360 controller |
| `--record <PATH>` | *(none)* | Append live game telemetry snapshots to a `.jsonl` file |
| `--replay <PATH>` | *(none)* | Loop-replay a recorded `.jsonl` file instead of live game data |
| `-h`, `--help` | — | Show CLI help and exit |
