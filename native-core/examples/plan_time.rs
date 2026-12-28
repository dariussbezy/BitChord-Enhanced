//! How long planning one pair takes: run it on one core (`taskset -c 0`), with an
//! empty `HOME`, or the study of a song is found from the last time.
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;
use native_core::decode::{SourceKind, SymphoniaDecoder};
static DECODE: AtomicU64 = AtomicU64::new(0);
static CALLS: AtomicU64 = AtomicU64::new(0);
fn decode(path: &str, start: f64, length: f64, mono: bool) -> Option<(Vec<f32>, u32, f64)> {
    let t = Instant::now();
    let mut decoder = SymphoniaDecoder::open(&SourceKind::parse(path), &HashMap::new()).ok()?;
    if start > 0.0 { decoder.seek_seconds(start).ok()?; }
    let (at, rate) = (decoder.position_seconds(), decoder.sample_rate());
    let want = (length * rate as f64) as usize * 2;
    let mut s = Vec::with_capacity(want);
    while s.len() < want { let c = decoder.read_stereo(4096).ok()?; if c.is_empty() { break } s.extend_from_slice(&c); }
    if mono { s = s.chunks_exact(2).map(|p| (p[0] + p[1]) * 0.5).collect() }
    DECODE.fetch_add(t.elapsed().as_millis() as u64, Ordering::Relaxed); CALLS.fetch_add(1, Ordering::Relaxed);
    if std::env::var("V").is_ok() { eprintln!("  decode {start:.0}+{length:.0} {mono}") }
    Some((s, rate, at))
}
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    println!("models {:?}", native_core::configure_analyzer(a[0].clone(), a[1].clone()));
    let len = |p: &str| SymphoniaDecoder::open(&SourceKind::parse(p), &HashMap::new()).unwrap().duration_seconds().unwrap();
    for round in 0..2 {
        DECODE.store(0, Ordering::Relaxed); CALLS.store(0, Ordering::Relaxed);
        let t = Instant::now();
        let p = native_core::analyzer::plan_pair_with_phrase_bars(&a[2], &a[3], "", "", false, 0.0, len(&a[2]), len(&a[3]), false, "BALANCED", true, 0, true, || 0.0, decode, |_| 0.0);
        println!("round {round}: {:.1} s wall, decode {} ms in {} calls, fade {:.1}", t.elapsed().as_secs_f64(), DECODE.load(Ordering::Relaxed), CALLS.load(Ordering::Relaxed), p.fade_seconds);
    }
}
