//! Whether two files are one recording.
//!
//! A better copy of the song playing takes its place only if it is the same
//! recording: not another take, not the instrumental, not a remix. This was
//! judged by [`crate::align`], which compares notes. A song that stays on a few
//! chords sounds like itself everywhere by its notes, so a true copy stood out
//! from "any other passage" by almost nothing and was refused.
//!
//! What tells recordings apart is how the energy moves between neighbouring
//! narrow bands from one instant to the next (Haitsma and Kalker's audio
//! fingerprint): one bit per pair of bands, forty times a second. A copy in
//! another codec, at another level or with another equaliser keeps most of
//! them. Any other recording, another passage of this one included, agrees
//! on half, as coins would.

use crate::align::{decode_mono, Spectrum, RATE};

const FFT: usize = 2048;
/// About 23 ms.
const HOP: usize = 256;
const FRAME_SECONDS: f64 = HOP as f64 / RATE;
/// The bands a phone speaker and every codec keep.
const LOWEST_HZ: f64 = 200.0;
const HIGHEST_HZ: f64 = 3_000.0;
const BITS: usize = 32;
/// How far apart the two instants of a bit are.
const STEP: usize = 3;
/// Uploads begin with more or less silence, or with a label's sting.
const REACH_SECONDS: f64 = 30.0;
const WINDOW_SECONDS: f64 = 8.0;
/// How far one passage may sit from where the whole song does.
const DRIFT_FRAMES: i64 = 6;
/// Measured on 39 songs. The same recording as Opus, AAC and MP3, moved, louder,
/// compressed and with another equaliser: up to 0.12, its passages to 0.14. The
/// label's own instrumental of the same song: from 0.18 and 0.26; the song
/// without its middle, where the voice is: from 0.35; other songs: 0.49.
const SAME_DISTANCE: f64 = 0.165;
const SAME_PASSAGE: f64 = 0.22;
/// How much closer a farther place must be: where a song repeats itself to the
/// sample, all its repeats fit as well.
const NEARER: f64 = 0.01;
/// Quieter than this share of the song's middling level says nothing.
const QUIET: f64 = 1e-4;

#[derive(Debug, Clone, PartialEq)]
pub struct Verdict {
    pub same: bool,
    /// Song time `t` is the other file's `t + offset`.
    pub offset: f64,
    /// Share of the bits that differ: 0 for a copy, 0.5 for strangers.
    pub distance: f64,
    /// The same in the worst passage but a tenth of them, first and last aside.
    pub worst: f64,
}

struct Prints {
    bits: Vec<u32>,
    heard: Vec<bool>,
}

/// None when either cannot be decoded or is too short to tell.
pub fn compare_files(song: &str, other: &str) -> Option<Verdict> {
    let song = prints(&decode_mono(song)?);
    let other = prints(&decode_mono(other)?);
    compare(&song, &other)
}

fn prints(signal: &[f32]) -> Prints {
    let edges: Vec<usize> = (0..=BITS + 1)
        .map(|k| {
            let hz = LOWEST_HZ * (HIGHEST_HZ / LOWEST_HZ).powf(k as f64 / (BITS + 1) as f64);
            (hz * FFT as f64 / RATE).round() as usize
        })
        .collect();
    let mut transform = Spectrum::new(FFT);
    let mut bands: Vec<[f64; BITS + 1]> = Vec::with_capacity(signal.len() / HOP);
    let mut levels = Vec::with_capacity(signal.len() / HOP);
    let mut start = 0;
    while start + FFT <= signal.len() {
        let spectrum = transform.magnitudes(&signal[start..start + FFT]);
        let mut row = [0f64; BITS + 1];
        let mut level = 0f64;
        for (band, value) in row.iter_mut().enumerate() {
            let energy: f64 = spectrum[edges[band]..edges[band + 1].max(edges[band] + 1)].iter().map(|m| m * m).sum();
            level += energy;
            *value = (energy + 1e-14).ln();
        }
        bands.push(row);
        levels.push(level);
        start += HOP;
    }
    let mut sorted = levels.clone();
    sorted.sort_unstable_by(f64::total_cmp);
    let floor = sorted.get(sorted.len() / 2).copied().unwrap_or(0.0) * QUIET;
    let mut bits = Vec::with_capacity(bands.len());
    let mut heard = Vec::with_capacity(bands.len());
    for n in STEP..bands.len() {
        let (now, before) = (&bands[n], &bands[n - STEP]);
        let mut word = 0u32;
        for b in 0..BITS {
            if (now[b] - now[b + 1]) - (before[b] - before[b + 1]) > 0.0 {
                word |= 1 << b;
            }
        }
        bits.push(word);
        heard.push(levels[n] > floor.max(1e-12) && levels[n - STEP] > floor.max(1e-12));
    }
    Prints { bits, heard }
}

/// Share of differing bits of `song[range]` against `other` moved by `lag`, and
/// how many frames that says it by. A passage heard in only one of them differs.
fn distance(song: &Prints, other: &Prints, range: std::ops::Range<usize>, lag: i64) -> (f64, usize) {
    let (mut wrong, mut count) = (0usize, 0usize);
    for i in range {
        let j = i as i64 + lag;
        if j < 0 || j as usize >= other.bits.len() {
            continue;
        }
        let j = j as usize;
        match (song.heard[i], other.heard[j]) {
            (true, true) => wrong += (song.bits[i] ^ other.bits[j]).count_ones() as usize,
            (false, false) => continue,
            _ => wrong += BITS / 2,
        }
        count += 1;
    }
    (if count == 0 { 0.5 } else { wrong as f64 / (count * BITS) as f64 }, count)
}

fn compare(song: &Prints, other: &Prints) -> Option<Verdict> {
    let window = (WINDOW_SECONDS / FRAME_SECONDS) as usize;
    let shorter = song.bits.len().min(other.bits.len());
    if shorter < window * 2 {
        return None;
    }
    let reach = (REACH_SECONDS / FRAME_SECONDS) as i64;
    let mut best = (0.5, 0i64);
    let mut settled = (f64::MAX, 0i64);
    for lag in (0..=reach).flat_map(|lag| [lag, -lag]) {
        let (d, count) = distance(song, other, 0..song.bits.len(), lag);
        if count * 10 < shorter * 7 {
            continue;
        }
        if d < best.0 {
            best = (d, lag);
        }
        // Beside the place it has, any gain counts; elsewhere only a clear one.
        let beside = (lag - settled.1).abs() <= DRIFT_FRAMES;
        if d < settled.0 - if beside { 0.0 } else { NEARER } {
            settled = (d, lag);
        }
    }
    if settled.0 < f64::MAX {
        best = settled;
    }
    let (whole, lag) = best;
    let mut passages: Vec<f64> = Vec::new();
    for start in (0..song.bits.len()).step_by(window) {
        let end = (start + window).min(song.bits.len());
        let Some((d, _)) = (lag - DRIFT_FRAMES..=lag + DRIFT_FRAMES)
            .map(|lag| distance(song, other, start..end, lag))
            .filter(|(_, count)| *count * 2 >= window)
            .min_by(|a, b| a.0.total_cmp(&b.0))
        else {
            continue;
        };
        passages.push(d);
    }
    let inner = if passages.len() > 4 { &passages[1..passages.len() - 1] } else { &passages[..] };
    let mut sorted = inner.to_vec();
    sorted.sort_unstable_by(f64::total_cmp);
    let worst = sorted.get(sorted.len().saturating_sub(1 + sorted.len() / 10)).copied().unwrap_or(0.5);
    Some(Verdict { same: whole <= SAME_DISTANCE && worst <= SAME_PASSAGE, offset: lag as f64 * FRAME_SECONDS, distance: whole, worst })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::f64::consts::PI;

    /// Chords with a melody and noise over them. The chords go round every four
    /// seconds, as a song that never leaves its loop; `voice` seeds the melody.
    fn song(seconds: f64, chords: u64, voice: u64) -> Vec<f32> {
        let roll = |seed: u64, n: u64| {
            let mut x = seed.wrapping_mul(0x9e37_79b9_7f4a_7c15) ^ n.wrapping_mul(0xd1b5_4a32_d192_ed03);
            x ^= x >> 29;
            x = x.wrapping_mul(0xbf58_476d_1ce4_e5b9);
            (x >> 33) as u32
        };
        let partial = |hz: f64, t: f64| (1..6).map(|k| (2.0 * PI * hz * k as f64 * t).sin() / k as f64).sum::<f64>();
        (0..(seconds * RATE) as usize)
            .map(|i| {
                let t = i as f64 / RATE;
                let bar = (t % 4.0) as u64;
                let chord: f64 = (0..3).map(|n| partial(160.0 * 2f64.powf((roll(chords, bar * 3 + n) % 12) as f64 / 12.0), t)).sum();
                let syllable = (t * 4.0) as u64;
                let gone = t * 4.0 - syllable as f64;
                let sung = partial(300.0 * 2f64.powf((roll(voice, syllable) % 18) as f64 / 12.0), t) * (1.0 - gone).powi(2);
                (0.05 * chord + 0.18 * sung + 0.01 * (roll(voice + 7, i as u64) as f64 / (1u64 << 31) as f64 * 2.0 - 1.0)) as f32
            })
            .collect()
    }

    fn judge(a: &[f32], b: &[f32]) -> Verdict {
        compare(&prints(a), &prints(b)).unwrap()
    }

    #[test]
    fn a_copy_of_a_song_that_never_leaves_its_loop_is_known() {
        let original = song(60.0, 3, 11);
        // Quieter, clipped, a little dirty, and half a second later.
        let mut copy = vec![0.0; (0.5 * RATE) as usize];
        copy.extend(original.iter().enumerate().map(|(i, s)| (s * 0.5).clamp(-0.12, 0.12) + if i % 3 == 0 { 0.001 } else { -0.001 }));
        let verdict = judge(&original, &copy);
        assert!(verdict.same && (verdict.offset - 0.5).abs() < 0.03, "{verdict:?}");
        assert_eq!(judge(&original, &original).offset, 0.0);
    }

    #[test]
    fn the_same_backing_under_another_voice_is_another_recording() {
        let verdict = judge(&song(60.0, 3, 11), &song(60.0, 3, 12));
        assert!(!verdict.same, "{verdict:?}");
    }

    #[test]
    fn another_song_and_another_cut_are_told_apart() {
        let original = song(80.0, 3, 11);
        assert!(!judge(&original, &song(80.0, 5, 12)).same);
        let cut = [&original[..(24.0 * RATE) as usize], &original[(40.0 * RATE) as usize..]].concat();
        assert!(!judge(&original, &cut).same);
        assert!(compare(&prints(&original[..RATE as usize]), &prints(&original)).is_none());
    }
}
