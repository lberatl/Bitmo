use std::env;
use std::io::{self, IsTerminal, Write};
use std::path::PathBuf;
use std::process::{self, Command};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, OnceLock};

use bitmo_companion::pad::{PadInitError, VIGEM_RELEASE_URL};
use bitmo_companion::server::{Config, Server, ServerError};

static CTRL_C_STOP: OnceLock<Arc<AtomicBool>> = OnceLock::new();

#[cfg(windows)]
mod win_ctrl {
    use std::sync::atomic::Ordering;
    use super::CTRL_C_STOP;

    #[link(name = "kernel32")]
    extern "system" {
        fn SetConsoleCtrlHandler(
            handler: Option<unsafe extern "system" fn(u32) -> i32>,
            add: i32,
        ) -> i32;
    }

    unsafe extern "system" fn handler(_ctrl_type: u32) -> i32 {
        if let Some(stop) = CTRL_C_STOP.get() {
            stop.store(true, Ordering::Relaxed);
            1
        } else {
            0
        }
    }

    pub fn install() {
        unsafe {
            let _ = SetConsoleCtrlHandler(Some(handler), 1);
        }
    }
}

#[cfg(target_os = "linux")]
mod unix_ctrl {
    use std::sync::atomic::Ordering;
    use super::CTRL_C_STOP;

    extern "C" fn handler(_sig: libc::c_int) {
        if let Some(stop) = CTRL_C_STOP.get() {
            stop.store(true, Ordering::Relaxed);
        }
    }

    pub fn install() {
        unsafe {
            libc::signal(libc::SIGINT, handler as *const () as libc::sighandler_t);
            libc::signal(libc::SIGTERM, handler as *const () as libc::sighandler_t);
        }
    }
}

#[derive(Debug, PartialEq)]
enum CliAction {
    Help,
    Run(Config),
}

fn usage() -> &'static str {
    "\
BitmoCompanion - Bitmo PC companion

USAGE:
    BitmoCompanion [OPTIONS]

OPTIONS:
    --bind <ADDR>           Local bind address [default: 0.0.0.0]
    --game-port <PORT>      UDP port the game sends telemetry to [default: 20777]
    --control-port <PORT>   UDP port the phone talks to [default: 20778]
    --rate <HZ>             Telemetry updates per second sent to the phone [default: 30]
    --serial <COMx>         Bluetooth outgoing COM port of the phone (e.g. COM5)
    --config <PATH>         JSON file overriding the button map
    --dry-run               Do not create a virtual Xbox 360 gamepad
    --record <PATH>         Append live game telemetry snapshots to this .jsonl file
    --replay <PATH>         Replay a recorded .jsonl file instead of live game data
    -h, --help              Print help information"
}

fn parse_args<I>(args: I) -> Result<CliAction, String>
where
    I: IntoIterator<Item = String>,
{
    let mut cfg = Config::default();
    let mut it = args.into_iter().peekable();

    let next_val = |flag: &str,
                    inline: Option<String>,
                    iter: &mut std::iter::Peekable<I::IntoIter>|
     -> Result<String, String> {
        if let Some(v) = inline {
            return Ok(v);
        }
        iter.next()
            .ok_or_else(|| format!("missing value for '{flag}'"))
    };

    while let Some(raw) = it.next() {
        if raw == "-h" || raw == "--help" {
            return Ok(CliAction::Help);
        }
        let (flag, inline) = match raw.split_once('=') {
            Some((f, v)) => (f.to_string(), Some(v.to_string())),
            None => (raw, None),
        };
        match flag.as_str() {
            "--bind" => {
                cfg.bind = next_val("--bind", inline, &mut it)?;
            }
            "--game-port" => {
                let v = next_val("--game-port", inline, &mut it)?;
                cfg.game_port = v
                    .parse::<u16>()
                    .map_err(|_| format!("invalid --game-port '{v}'"))?;
            }
            "--control-port" => {
                let v = next_val("--control-port", inline, &mut it)?;
                cfg.control_port = v
                    .parse::<u16>()
                    .map_err(|_| format!("invalid --control-port '{v}'"))?;
            }
            "--rate" => {
                let v = next_val("--rate", inline, &mut it)?;
                let rate = v
                    .parse::<u32>()
                    .map_err(|_| format!("invalid --rate '{v}'"))?;
                if rate == 0 {
                    return Err("--rate must be >= 1".to_string());
                }
                cfg.rate = rate;
            }
            "--serial" => {
                cfg.serial = Some(next_val("--serial", inline, &mut it)?);
            }
            "--config" => {
                cfg.config = Some(PathBuf::from(next_val("--config", inline, &mut it)?));
            }
            "--dry-run" => {
                if inline.is_some() {
                    return Err("--dry-run takes no value".to_string());
                }
                cfg.dry_run = true;
            }
            "--record" => {
                cfg.record = Some(PathBuf::from(next_val("--record", inline, &mut it)?));
            }
            "--replay" => {
                cfg.replay = Some(PathBuf::from(next_val("--replay", inline, &mut it)?));
            }
            other => {
                return Err(format!("unknown argument '{other}' (try --help)"));
            }
        }
    }

    Ok(CliAction::Run(cfg))
}

fn wait_for_enter() {
    if io::stdin().is_terminal() {
        print!("Kapatmak için Enter'a basın / Press Enter to close...");
        let _ = io::stdout().flush();
        let mut line = String::new();
        let _ = io::stdin().read_line(&mut line);
    }
}

fn handle_vigem_missing(detail: &str) {
    eprintln!("ViGEmBus sürücüsü gerekli (tek seferlik kurulum)");
    eprintln!("  {VIGEM_RELEASE_URL}");
    eprintln!("  (Detay: {detail} | Sürücüsüz test için --dry-run kullanabilirsiniz)");

    if io::stdin().is_terminal() {
        print!("İndirme sayfasını aç? [E/h]: ");
        let _ = io::stdout().flush();
        let mut answer = String::new();
        if let Ok(n) = io::stdin().read_line(&mut answer) {
            if n > 0 {
                let ans = answer.trim().to_ascii_lowercase();
                if ans.is_empty() || matches!(ans.as_str(), "e" | "evet" | "y" | "yes") {
                    #[cfg(windows)]
                    {
                        let _ = Command::new("cmd")
                            .args(["/c", "start", VIGEM_RELEASE_URL])
                            .status();
                    }
                    #[cfg(not(windows))]
                    {
                        let _ = Command::new("xdg-open").arg(VIGEM_RELEASE_URL).status();
                    }
                }
            }
        }
    }
    wait_for_enter();
}

fn main() {
    let cfg = match parse_args(env::args().skip(1)) {
        Ok(CliAction::Help) => {
            println!("{}", usage());
            return;
        }
        Ok(CliAction::Run(c)) => c,
        Err(msg) => {
            eprintln!("ERROR: {msg}");
            eprintln!("{}", usage());
            wait_for_enter();
            process::exit(2);
        }
    };

    let srv = match Server::new(cfg) {
        Ok(s) => s,
        Err(ServerError::Pad(PadInitError::VigemMissing(detail))) => {
            handle_vigem_missing(&detail);
            process::exit(1);
        }
        Err(ServerError::Pad(PadInitError::UinputUnavailable(detail))) => {
            eprintln!("Linux sanal Xbox 360 gamepad (/dev/uinput) başlatılamadı.");
            eprintln!("  Detay: {detail}");
            eprintln!("  Çözüm: sudo modprobe uinput && sudo chmod 0666 /dev/uinput");
            eprintln!("  Kalıcı udev kuralı: echo 'KERNEL==\"uinput\", MODE=\"0660\", GROUP=\"input\", TAG+=\"uaccess\"' | sudo tee /etc/udev/rules.d/99-bitmo-uinput.rules && sudo udevadm control --reload-rules && sudo udevadm trigger");
            eprintln!("  (Sürücüsüz test için --dry-run kullanabilirsiniz)");
            wait_for_enter();
            process::exit(1);
        }
        Err(ServerError::Pad(PadInitError::UnsupportedPlatform)) => {
            eprintln!(
                "Virtual Xbox 360 gamepad is only available on Windows (ViGEmBus) and Linux (/dev/uinput). Run with --dry-run."
            );
            process::exit(1);
        }
        Err(e) => {
            eprintln!("ERROR: {e}");
            wait_for_enter();
            process::exit(1);
        }
    };

    let _ = CTRL_C_STOP.set(srv.handle().stop_flag());
    #[cfg(windows)]
    win_ctrl::install();
    #[cfg(target_os = "linux")]
    unix_ctrl::install();

    if let Err(e) = srv.run() {
        eprintln!("ERROR: {e}");
        wait_for_enter();
        process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_cli_defaults_and_overrides() {
        let CliAction::Run(def) = parse_args(Vec::<String>::new()).unwrap() else {
            panic!("expected Run");
        };
        assert_eq!(def.bind, "0.0.0.0");
        assert_eq!(def.game_port, 20777);
        assert_eq!(def.control_port, 20778);
        assert_eq!(def.rate, 30);
        assert!(!def.dry_run);
        assert!(def.serial.is_none());

        let args = [
            "--bind",
            "127.0.0.1",
            "--game-port=21000",
            "--control-port",
            "21001",
            "--rate",
            "60",
            "--serial",
            "COM5",
            "--config",
            "map.json",
            "--dry-run",
            "--record=out.jsonl",
            "--replay",
            "in.jsonl",
        ]
        .into_iter()
        .map(String::from);

        let CliAction::Run(c) = parse_args(args).unwrap() else {
            panic!("expected Run");
        };
        assert_eq!(c.bind, "127.0.0.1");
        assert_eq!(c.game_port, 21000);
        assert_eq!(c.control_port, 21001);
        assert_eq!(c.rate, 60);
        assert_eq!(c.serial.as_deref(), Some("COM5"));
        assert_eq!(c.config, Some(PathBuf::from("map.json")));
        assert!(c.dry_run);
        assert_eq!(c.record, Some(PathBuf::from("out.jsonl")));
        assert_eq!(c.replay, Some(PathBuf::from("in.jsonl")));
    }

    #[test]
    fn test_cli_help_and_errors() {
        assert_eq!(
            parse_args(["--help".to_string()]).unwrap(),
            CliAction::Help
        );
        assert!(parse_args(["--rate".to_string(), "0".to_string()]).is_err());
        assert!(parse_args(["--unknown".to_string()]).is_err());
    }
}
