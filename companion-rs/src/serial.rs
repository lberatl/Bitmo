//! Bluetooth RFCOMM / serial COM port transport with byte-stream deframing.

use std::collections::VecDeque;
use std::io::{ErrorKind, Read, Write};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use crate::protocol::{INPUT_SIZE, PAD_SIZE};

const MAX_OUTBOUND_QUEUE: usize = 2;

/// Extracts valid phone->PC frames (`[len u8][27 or 39 bytes]`) from a stream buffer.
/// Unknown length bytes are skipped one byte at a time to resynchronize.
pub fn deframe(buf: &mut Vec<u8>) -> Vec<Vec<u8>> {
    let mut frames = Vec::new();
    let mut pos = 0;
    while pos < buf.len() {
        let n = buf[pos] as usize;
        if n != INPUT_SIZE && n != PAD_SIZE {
            pos += 1;
            continue;
        }
        if buf.len() - pos < 1 + n {
            break;
        }
        frames.push(buf[pos + 1..pos + 1 + n].to_vec());
        pos += 1 + n;
    }
    if pos > 0 {
        buf.drain(..pos);
    }
    frames
}

/// Encodes a PC->phone telemetry payload as `[len u16 LE][json]`.
pub fn encode_frame(payload: &[u8]) -> Vec<u8> {
    let len = u16::try_from(payload.len()).unwrap_or(u16::MAX);
    let mut out = Vec::with_capacity(2 + len as usize);
    out.extend_from_slice(&len.to_le_bytes());
    out.extend_from_slice(&payload[..len as usize]);
    out
}

pub enum SerialEvent {
    Frame(Vec<u8>),
    Closed,
}

struct OutQueue {
    queue: Mutex<VecDeque<Vec<u8>>>,
    cvar: Condvar,
}

impl OutQueue {
    fn new() -> Self {
        Self {
            queue: Mutex::new(VecDeque::with_capacity(MAX_OUTBOUND_QUEUE)),
            cvar: Condvar::new(),
        }
    }

    fn push_perishable(&self, frame: Vec<u8>) {
        let mut q = self.queue.lock().unwrap();
        if q.len() >= MAX_OUTBOUND_QUEUE {
            q.pop_front(); // drop oldest perishable telemetry
        }
        q.push_back(frame);
        self.cvar.notify_one();
    }

    fn pop_timeout(&self, timeout: Duration) -> Option<Vec<u8>> {
        let q = self.queue.lock().unwrap();
        let (mut q, _) = self
            .cvar
            .wait_timeout_while(q, timeout, |q| q.is_empty())
            .unwrap();
        q.pop_front()
    }

    fn wake(&self) {
        self.cvar.notify_all();
    }
}

pub struct SerialLink {
    out: Arc<OutQueue>,
    stop: Arc<AtomicBool>,
    reader_handle: Option<JoinHandle<()>>,
    writer_handle: Option<JoinHandle<()>>,
}

impl SerialLink {
    pub fn start<F>(port_name: String, stop: Arc<AtomicBool>, on_event: F) -> Self
    where
        F: Fn(SerialEvent) + Send + 'static,
    {
        let out = Arc::new(OutQueue::new());
        let shared_writer: Arc<Mutex<Option<Box<dyn serialport::SerialPort>>>> =
            Arc::new(Mutex::new(None));

        let writer_stop = Arc::clone(&stop);
        let writer_out = Arc::clone(&out);
        let writer_port = Arc::clone(&shared_writer);
        let writer_handle = thread::spawn(move || {
            while !writer_stop.load(Ordering::Relaxed) {
                if let Some(data) = writer_out.pop_timeout(Duration::from_millis(250)) {
                    let mut guard = writer_port.lock().unwrap();
                    if let Some(ser) = guard.as_mut() {
                        let _ = ser.write_all(&data);
                    }
                }
            }
        });

        let reader_stop = Arc::clone(&stop);
        let reader_port = Arc::clone(&shared_writer);
        let reader_handle = thread::spawn(move || {
            let mut warned = false;
            while !reader_stop.load(Ordering::Relaxed) {
                let opened = serialport::new(&port_name, 115_200)
                    .timeout(Duration::from_millis(200))
                    .open();
                let mut ser = match opened {
                    Ok(s) => s,
                    Err(e) => {
                        if !warned {
                            println!(
                                "[bt] cannot open {} yet ({}); retrying every 2 s",
                                port_name, e
                            );
                            warned = true;
                        }
                        sleep_interruptible(&reader_stop, Duration::from_secs(2));
                        continue;
                    }
                };
                warned = false;
                println!("[bt] {} open", port_name);

                if let Ok(cloned) = ser.try_clone() {
                    *reader_port.lock().unwrap() = Some(cloned);
                }

                let mut buf = Vec::with_capacity(512);
                let mut chunk = [0u8; 256];
                loop {
                    if reader_stop.load(Ordering::Relaxed) {
                        break;
                    }
                    match ser.read(&mut chunk) {
                        Ok(0) => {
                            println!("[bt] {} closed (EOF)", port_name);
                            break;
                        }
                        Ok(n) => {
                            buf.extend_from_slice(&chunk[..n]);
                            for frame in deframe(&mut buf) {
                                on_event(SerialEvent::Frame(frame));
                            }
                        }
                        Err(e)
                            if matches!(
                                e.kind(),
                                ErrorKind::TimedOut | ErrorKind::WouldBlock | ErrorKind::Interrupted
                            ) =>
                        {
                            continue;
                        }
                        Err(e) => {
                            println!("[bt] {} closed ({})", port_name, e);
                            break;
                        }
                    }
                }

                *reader_port.lock().unwrap() = None;
                drop(ser);
                if reader_stop.load(Ordering::Relaxed) {
                    return;
                }
                on_event(SerialEvent::Closed);
                sleep_interruptible(&reader_stop, Duration::from_secs(1));
            }
        });

        Self {
            out,
            stop,
            reader_handle: Some(reader_handle),
            writer_handle: Some(writer_handle),
        }
    }

    pub fn send(&self, payload: &[u8]) {
        self.out.push_perishable(encode_frame(payload));
    }

    pub fn shutdown(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        self.out.wake();
        if let Some(h) = self.reader_handle.take() {
            let _ = h.join();
        }
        if let Some(h) = self.writer_handle.take() {
            let _ = h.join();
        }
    }
}

impl Drop for SerialLink {
    fn drop(&mut self) {
        self.shutdown();
    }
}

fn sleep_interruptible(stop: &AtomicBool, total: Duration) {
    let step = Duration::from_millis(50);
    let mut elapsed = Duration::ZERO;
    while elapsed < total && !stop.load(Ordering::Relaxed) {
        let rem = (total - elapsed).min(step);
        thread::sleep(rem);
        elapsed += rem;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::protocol::{pack_input, pack_pad, MAGIC, T_INPUT, T_PAD};

    #[test]
    fn test_deframe_skips_garbage_and_parses_input_then_pad() {
        let pk = pack_input(MAGIC, T_INPUT, 1, 4242, 0.25, 0.5, 0.0, 2);
        let mut buf = vec![0xff, 0x00, pk.len() as u8];
        buf.extend_from_slice(&pk);

        let frames = deframe(&mut buf);
        assert_eq!(frames.len(), 1);
        assert_eq!(frames[0].as_slice(), pk.as_slice());
        assert!(buf.is_empty());

        let pp = pack_pad(MAGIC, T_PAD, 2, 4300, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1);
        buf.push(pp.len() as u8);
        buf.extend_from_slice(&pp);

        let frames2 = deframe(&mut buf);
        assert_eq!(frames2.len(), 1);
        assert_eq!(frames2[0].as_slice(), pp.as_slice());
        assert!(buf.is_empty());
    }

    #[test]
    fn test_deframe_partial_chunks_and_outbound_framing() {
        let pk = pack_input(MAGIC, T_INPUT, 7, 1000, -0.5, 1.0, 0.0, 3);
        let mut buf = vec![0x99, pk.len() as u8];
        buf.extend_from_slice(&pk[..10]);

        assert!(deframe(&mut buf).is_empty());
        assert_eq!(buf.len(), 1 + 10);

        buf.extend_from_slice(&pk[10..]);
        let frames = deframe(&mut buf);
        assert_eq!(frames, vec![pk.to_vec()]);
        assert!(buf.is_empty());

        let json = br#"{"source":"none"}"#;
        let framed = encode_frame(json);
        let n = u16::from_le_bytes([framed[0], framed[1]]) as usize;
        assert_eq!(n, json.len());
        assert_eq!(&framed[2..2 + n], json);
    }
}
