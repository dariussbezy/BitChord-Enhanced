//! Writes down what is sung in a song nobody has a lyric for.
//!
//! OpenAI's Whisper (MIT), run by the engine that also hears beats and voices.
//! A song is heard in windows of half a minute, each begun where the last line
//! of the one before it ended, and every line comes with when it is sung. The
//! words' own times are found afterwards by [`crate::lyric_fit`].
//!
//! The model was made for speech. Over a band it now and then says the same
//! thing again and again, or writes a sentence into a solo, and both are told by
//! how sure it was of its words and how much they repeat.

use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Mutex, OnceLock};

use rten::Model;
use rten_tensor::prelude::*;
use rten_tensor::NdTensor;

pub(crate) const RATE: usize = 16_000;
const WINDOW_SECONDS: f64 = 30.0;
const FFT: usize = 400;
const HOP: usize = 160;
const FRAMES: usize = 3_000;

const END: usize = 50_257;
const START: usize = 50_258;
const FIRST_LANGUAGE: usize = 50_259;
/// The most words a window may hold.
const LONGEST: usize = 200;
/// Less sure than this of its words, on average, a line is left out.
const SURE: f32 = -1.1;
/// Below this and likely silent, a window holds no singing.
const SILENT: f32 = 0.6;
/// How much likelier a language the listener has chosen is made.
const OWN_LANGUAGE: f32 = 1.5;
/// A line is broken where it is longer than this many letters.
const LINE_LETTERS: usize = 44;

/// The languages the model tells apart, in its own order.
const LANGUAGES: &[&str] = &[
    "en", "zh", "de", "es", "ru", "ko", "fr", "ja", "pt", "tr", "pl", "ca", "nl", "ar", "sv", "it", "id", "hi", "fi", "vi", "he",
    "uk", "el", "ms", "cs", "ro", "da", "hu", "ta", "no", "th", "ur", "hr", "bg", "lt", "la", "mi", "ml", "cy", "sk", "te", "fa",
    "lv", "bn", "sr", "az", "sl", "kn", "et", "mk", "br", "eu", "is", "hy", "ne", "mn", "bs", "kk", "sq", "sw", "gl", "mr", "pa",
    "si", "km", "sn", "yo", "so", "af", "oc", "ka", "be", "tg", "sd", "gu", "am", "yi", "lo", "uz", "fo", "ht", "ps", "tk", "nn",
    "mt", "sa", "lb", "my", "bo", "tl", "mg", "as", "tt", "haw", "ln", "ha", "ba", "jw", "su", "yue",
];

#[derive(Clone, Debug, PartialEq)]
pub struct WrittenLine {
    pub start_ms: i64,
    pub end_ms: i64,
    pub text: String,
}

/// The two halves of the model, read from their files as they are needed.
pub struct Writer {
    encoder: Model,
    decoder: Model,
    bands: usize,
    /// Where the marks after the languages begin: the larger model knows one
    /// language more.
    transcribe: usize,
    no_speech: usize,
    no_times: usize,
}

impl Writer {
    pub fn load(encoder: &Path, decoder: &Path) -> Result<Self, String> {
        let open = |path: &Path| {
            // Read in as it is used: the weights are most of a gigabyte, and
            // pages of a file are the system's to take back.
            // SAFETY: the file was verified, and is replaced by renaming, never
            // written to in place.
            unsafe { Model::load_mmap(path) }.map_err(|e| format!("{}: {e}", path.display()))
        };
        let encoder = open(encoder)?;
        let decoder = open(decoder)?;
        let input = *encoder.input_ids().first().ok_or("no input")?;
        let bands = encoder.node_info(input).and_then(|info| info.shape())
            .and_then(|shape| match &shape.get(1).cloned() { Some(rten::Dimension::Fixed(n)) => Some(*n), _ => None })
            .unwrap_or(80);
        let languages = if bands == 128 { 100 } else { 99 };
        let after = FIRST_LANGUAGE + languages;
        Ok(Self { encoder, decoder, bands, transcribe: after + 1, no_speech: after + 4, no_times: after + 5 })
    }

    /// Writes the song down, from `decode`'s mono sound at [`RATE`]: from where
    /// the listener is to the end first, and then what came before that. The
    /// lines so far are handed on with how much is done, and `false` in answer
    /// stops it.
    pub fn write(
        &self, seconds: f64, from: f64, languages: &[String], decode: impl Fn(f64, f64) -> Option<Vec<f32>>,
        mut heard: impl FnMut(f64, &[WrittenLine]) -> bool,
    ) -> Result<Vec<WrittenLine>, String> {
        let from = if from < WINDOW_SECONDS || from > seconds - WINDOW_SECONDS { 0.0 } else { from };
        let (mut before, mut after): (Vec<WrittenLine>, Vec<WrittenLine>) = (Vec::new(), Vec::new());
        let mut language = None;
        for (begin, end) in [(from, seconds), (0.0, from)] {
            let mut at = begin;
            while at < end - 1.0 {
                let long = WINDOW_SECONDS.min(end - at);
                let Some(sound) = decode(at, long) else { return Err("no sound".into()) };
                let mut next = at + WINDOW_SECONDS;
                if !quiet(&sound) {
                    let song = self.listen(&sound)?;
                    let window = self.read(&song, language, languages)?;
                    if window.sung {
                        // Told by the first window it is sure of, not by an intro.
                        if window.sure > -0.7 { language.get_or_insert(window.language); }
                        if at + WINDOW_SECONDS < end && window.until > 1.0 { next = at + window.until }
                        let base = (at * 1000.0) as i64;
                        let lines = if begin < from { &mut before } else { &mut after };
                        for line in window.lines {
                            let line = WrittenLine { start_ms: base + line.start_ms, end_ms: base + line.end_ms, text: line.text };
                            if line.start_ms as f64 >= end * 1000.0 || repeated(lines, &line) { continue }
                            lines.push(line);
                        }
                    }
                }
                at = next.max(at + 1.0);
                let done = if begin < from { seconds - from + at.min(from) } else { at.min(seconds) - from };
                let so_far = finished(&before, &after);
                if !heard((done / seconds).clamp(0.0, 1.0), &so_far) { return Ok(so_far) }
            }
        }
        Ok(finished(&before, &after))
    }

    fn listen(&self, sound: &[f32]) -> Result<Song, String> {
        let mel = spectrogram(sound, self.bands);
        let input = NdTensor::from_data([1, self.bands, FRAMES], mel);
        let id = *self.encoder.input_ids().first().ok_or("no input")?;
        let out = crate::analyzer::models::paced(|| {
            self.encoder.run(vec![(id, input.view().into())], self.encoder.output_ids(), Some(crate::analyzer::models::run_options()))
        }).map_err(|e| e.to_string())?;
        let [keys, values] = &out[..] else { return Err("two outputs expected".into()) };
        let (keys, values) = (keys.as_tensor_view::<f32>().ok_or("keys")?, values.as_tensor_view::<f32>().ok_or("values")?);
        let shape = keys.shape().to_vec();
        let (layers, heard, width) = (shape[0], shape[2], shape[3]);
        let heads = width / 64;
        let (keys, values) = (keys.to_vec(), values.to_vec());
        // As the decoder takes them: by head, and the keys turned on their side.
        let part = |all: &[f32], layer: usize, turned: bool| {
            let all = &all[layer * heard * width..(layer + 1) * heard * width];
            let mut out = vec![0.0f32; heard * width];
            for (at, row) in all.chunks_exact(width).enumerate() {
                for (head, piece) in row.chunks_exact(64).enumerate() {
                    let base = head * 64 * heard;
                    if turned { for (i, v) in piece.iter().enumerate() { out[base + i * heard + at] = *v } }
                    else { out[base + at * 64..base + at * 64 + 64].copy_from_slice(piece) }
                }
            }
            out
        };
        Ok(Song {
            heads,
            keys: (0..layers).map(|l| NdTensor::from_data([1, heads, 64, heard], part(&keys, l, true))).collect(),
            values: (0..layers).map(|l| NdTensor::from_data([1, heads, heard, 64], part(&values, l, false))).collect(),
        })
    }

    fn read(&self, song: &Song, language: Option<usize>, own: &[String]) -> Result<Window, String> {
        let heads = song.heads;
        let layers = song.keys.len();
        let mut keys: Vec<rten::Value> = (0..layers).map(|_| NdTensor::<f32, 4>::zeros([1, heads, 64, 0]).into()).collect();
        let mut values: Vec<rten::Value> = (0..layers).map(|_| NdTensor::<f32, 4>::zeros([1, heads, 0, 64]).into()).collect();
        let mut place = 0i32;
        let ids = self.decoder.input_ids().to_vec();
        let outs = self.decoder.output_ids().to_vec();
        if ids.len() != 2 + 4 * layers || outs.len() != 1 + 2 * layers { return Err("unexpected decoder".into()) }
        // One word at a time, which is all that is ever asked of it.
        let mut step = |token: usize| -> Result<Vec<f32>, String> {
            let given = NdTensor::from_data([1], vec![token as i32]);
            let at = NdTensor::from_data([1], vec![place]);
            let mut inputs: Vec<(rten::NodeId, rten::ValueOrView)> = vec![(ids[0], given.view().into()), (ids[1], at.view().into())];
            for i in 0..layers {
                let of = 2 + 4 * i;
                inputs.push((ids[of], std::mem::replace(&mut keys[i], blank()).into()));
                inputs.push((ids[of + 1], std::mem::replace(&mut values[i], blank()).into()));
                inputs.push((ids[of + 2], song.keys[i].view().into()));
                inputs.push((ids[of + 3], song.values[i].view().into()));
            }
            let out = crate::analyzer::models::paced(|| {
                self.decoder.run(inputs, &outs, Some(crate::analyzer::models::run_options()))
            }).map_err(|e| e.to_string())?;
            place += 1;
            let mut out = out.into_iter();
            let logits = out.next().ok_or("logits")?;
            for i in 0..layers {
                keys[i] = out.next().ok_or("keys")?;
                values[i] = out.next().ok_or("values")?;
            }
            logits.as_tensor_view::<f32>().map(|view| view.to_vec()).ok_or_else(|| "logits".into())
        };

        let first = step(START)?;
        let words = first.len();
        let row = &first[..];
        let quiet = share(row, self.no_speech);
        let language = language.unwrap_or_else(|| {
            (FIRST_LANGUAGE..self.transcribe - 1).max_by(|&a, &b| {
                let of = |t: usize| {
                    let code = LANGUAGES[t - FIRST_LANGUAGE];
                    row[t] + if own.iter().any(|l| l == code) { OWN_LANGUAGE } else { 0.0 }
                };
                of(a).total_cmp(&of(b))
            }).unwrap_or(FIRST_LANGUAGE)
        });
        step(language)?;
        let mut logits = step(self.transcribe)?;
        let times = self.no_times + 1;
        let mut said: Vec<usize> = Vec::new();
        let mut sure = 0.0f32;
        let mut run: Vec<(usize, usize, Vec<usize>, f32)> = Vec::new();
        let (mut open, mut part, mut part_sure): (Option<usize>, Vec<usize>, f32) = (None, Vec::new(), 0.0);
        for index in 0..LONGEST {
            let row = &mut logits[..];
            constrain(row, &said, times, index == 0);
            let whole = log_sum(row);
            // A time is taken when all times together are likelier than any word.
            let by_time = log_sum(&row[times..]) - whole;
            let best_word = row[..times].iter().copied().fold(f32::NEG_INFINITY, f32::max) - whole;
            let range = if by_time > best_word { times..words } else { 0..words };
            let token = range.max_by(|&a, &b| row[a].total_cmp(&row[b])).unwrap_or(END);
            let value = row[token] - whole;
            if token == END { break }
            said.push(token);
            if token >= times {
                let time = token - times;
                match open {
                    Some(from) if !part.is_empty() => {
                        run.push((from, time, std::mem::take(&mut part), std::mem::take(&mut part_sure)));
                        open = None;
                    }
                    _ => open = Some(time),
                }
            } else {
                part.push(token);
                part_sure += value;
                sure += value;
                if stuck(&said) { part.clear(); break }
            }
            logits = step(token)?;
        }
        // Cut off at the end of the window: heard again at the head of the next.
        let until = match open { Some(from) if !run.is_empty() => from as f64 * 0.02, _ => run.last().map_or(0.0, |r| r.1 as f64 * 0.02) };
        if run.is_empty() && !part.is_empty() {
            let end = (WINDOW_SECONDS / 0.02) as usize;
            run.push((open.unwrap_or(0), end, part, part_sure));
        }
        let count = said.iter().filter(|&&t| t < END).count().max(1) as f32;
        let sure = sure / count;
        let sung = !run.is_empty() && !(quiet > SILENT && sure < -0.8);
        let lines = run.into_iter().filter_map(|(from, to, tokens, sum)| {
            let text = text_of(&tokens);
            (sum / tokens.len() as f32 >= SURE && text.chars().any(char::is_alphabetic) && !said_of_music(&text)).then_some(
                WrittenLine { start_ms: from as i64 * 20, end_ms: (to as i64 * 20).max(from as i64 * 20 + 200), text })
        }).collect();
        Ok(Window { lines, sung, sure, until, language })
    }
}

/// What the first half made of a window, as the second takes it, by layer.
struct Song {
    heads: usize,
    keys: Vec<NdTensor<f32, 4>>,
    values: Vec<NdTensor<f32, 4>>,
}

fn blank() -> rten::Value { NdTensor::<f32, 1>::zeros([0]).into() }

struct Window {
    lines: Vec<WrittenLine>,
    sung: bool,
    sure: f32,
    /// Where the last whole line ended, in seconds of the window.
    until: f64,
    language: usize,
}

/// What may be said next: times go up and come in pairs, and nothing but a
/// time begins a window.
fn constrain(row: &mut [f32], said: &[usize], times: usize, first: bool) {
    const NEVER: f32 = f32::NEG_INFINITY;
    for value in &mut row[START..times] { *value = NEVER }
    // Notes and brackets around them are how it writes that there is music.
    if first { row[END] = NEVER }
    let last_time = said.iter().rev().find(|&&t| t >= times).copied();
    let time = |t: Option<&usize>| t.is_some_and(|&t| t >= times);
    let (last, before) = (time(said.last()), said.len() < 2 || time(said.get(said.len().wrapping_sub(2))));
    if first {
        for value in &mut row[..times] { *value = NEVER }
        // No later than a second in, unless nothing is sung before that.
        return;
    }
    if last {
        if before && said.len() >= 2 { for value in &mut row[times..] { *value = NEVER } }
        else if said.len() >= 2 { for value in &mut row[..END] { *value = NEVER } }
        else { for value in &mut row[times..] { *value = NEVER } }
    }
    if let Some(since) = last_time {
        // The one that opens a line may be the one that closed the last.
        let from = if last && !before { since } else { since + 1 };
        for value in &mut row[times..from.min(times + 1501)] { *value = NEVER }
    }
}

fn log_sum(row: &[f32]) -> f32 {
    let top = row.iter().copied().fold(f32::NEG_INFINITY, f32::max);
    if !top.is_finite() { return top }
    top + row.iter().map(|v| (v - top).exp()).sum::<f32>().ln()
}

fn share(row: &[f32], token: usize) -> f32 { (row[token] - log_sum(row)).exp() }

/// Whether it says the same few words over and over, which it does over music
/// it cannot make out.
fn stuck(said: &[usize]) -> bool {
    let words: Vec<usize> = said.iter().copied().filter(|&t| t < END).collect();
    (1..=12).any(|long| {
        let times = if long <= 2 { 10 } else { 5 };
        words.len() >= long * times && words[words.len() - long * times..].chunks(long).all(|c| c == &words[words.len() - long..])
    })
}

/// Sentences it has learned from the ends of videos, and writes into silence.
pub(crate) fn said_of_music(text: &str) -> bool {
    let plain = text.to_lowercase();
    ["♪", "subtitle", "amara.org", "thanks for watching", "thank you for watching", "untertitel", "subtitr", "sous-titr", "legendas"]
        .iter().any(|mark| plain.contains(mark))
        || ["music", "musik", "musique", "musica", "música", "muzică", "muzica", "applause"].contains(&bare(&plain))
        || plain.starts_with('[') && plain.ends_with(']') || plain.starts_with('*') && plain.ends_with('*')
}

/// The same line three times running at no pace anyone sings.
fn repeated(lines: &[WrittenLine], line: &WrittenLine) -> bool {
    lines.len() >= 6 && lines[lines.len() - 6..].iter().all(|l| l.text == line.text)
}

pub(crate) fn quiet(sound: &[f32]) -> bool {
    sound.len() < RATE / 2 || sound.iter().map(|v| v * v).sum::<f32>() / (sound.len() as f32) < 1e-7
}

fn text_of(tokens: &[usize]) -> String {
    static WORDS: OnceLock<Vec<&'static [u8]>> = OnceLock::new();
    let words = WORDS.get_or_init(|| {
        let mut rest: &'static [u8] = include_bytes!("../assets/song_words.bin");
        let mut out = Vec::with_capacity(END);
        while let Some((&long, tail)) = rest.split_first() {
            let (word, next) = tail.split_at(long as usize);
            out.push(word);
            rest = next;
        }
        out
    });
    let bytes: Vec<u8> = tokens.iter().filter_map(|&t| words.get(t)).flat_map(|w| w.iter().copied()).collect();
    String::from_utf8_lossy(&bytes).trim().to_string()
}

/// Lines as they are read on a screen, with the second voice in brackets behind
/// the line it answers, which is how a lyric says so.
pub(crate) fn finished(before: &[WrittenLine], after: &[WrittenLine]) -> Vec<WrittenLine> {
    let mut lines: Vec<WrittenLine> = before.iter().chain(after).cloned().collect();
    refrain(&mut lines);
    let mut out: Vec<WrittenLine> = Vec::new();
    for line in lines {
        if let Some(last) = out.last_mut().filter(|last| echoes(last, &line)) {
            last.text = format!("{} ({})", last.text, bare(&line.text));
            last.end_ms = last.end_ms.max(line.end_ms);
        } else { split(line, &mut out) }
    }
    out
}

pub(crate) fn words_of(text: &str) -> Vec<String> {
    text.split_whitespace()
        .map(|w| w.chars().filter(|c| c.is_alphanumeric()).flat_map(char::to_lowercase).collect::<String>())
        .filter(|w| !w.is_empty()).collect()
}

fn bare(text: &str) -> &str { text.trim_matches(|c: char| !c.is_alphanumeric()) }

/// A few words right behind a line that only say its end again, or its middle:
/// somebody else answering.
fn echoes(line: &WrittenLine, next: &WrittenLine) -> bool {
    if line.text.ends_with(')') || next.start_ms - line.end_ms > 400 { return false }
    let (said, again) = (words_of(&line.text), words_of(&next.text));
    !again.is_empty() && again.len() <= 3 && again.len() < said.len() && said.windows(again.len()).any(|w| w == &again[..])
}

/// The same word or two after line upon line of different words is a second
/// voice that answers each of them.
fn refrain(lines: &mut [WrittenLine]) {
    let tail = |line: &WrittenLine| {
        let (head, tail) = line.text.rsplit_once(", ")?;
        let words = words_of(tail);
        (words.len() <= 3 && !words.is_empty() && words_of(head).len() >= 2).then(|| (words.join(" "), words_of(head).join(" ")))
    };
    let tails: Vec<_> = lines.iter().map(tail).collect();
    for (line, own) in lines.iter_mut().zip(&tails) {
        let Some((word, _)) = own else { continue };
        let mut heads: Vec<&str> = tails.iter().flatten().filter(|t| t.0 == *word).map(|t| t.1.as_str()).collect();
        heads.sort_unstable();
        heads.dedup();
        if heads.len() < 4 { continue }
        if let Some((head, tail)) = line.text.rsplit_once(", ") { line.text = format!("{head} ({})", bare(tail)) }
    }
}

/// Breaks a long line where it breathes, or else near its middle.
pub(crate) fn split(line: WrittenLine, out: &mut Vec<WrittenLine>) {
    let letters = line.text.chars().count();
    if letters <= LINE_LETTERS || line.text.contains('(') { return out.push(line) }
    let middle = letters as f64 / 2.0;
    let mut best: Option<(f64, usize, usize)> = None;
    let mut before = ' ';
    for (index, (at, letter)) in line.text.char_indices().enumerate() {
        if letter == ' ' && index > 7 && letters - index > 7 {
            let breath = if ",.!?;:".contains(before) { 0.0 } else { 14.0 };
            let cost = (index as f64 - middle).abs() + breath;
            if best.map_or(true, |b| cost < b.0) { best = Some((cost, at, index)) }
        }
        before = letter;
    }
    let Some((_, at, index)) = best else { return out.push(line) };
    let cut = line.start_ms + (line.end_ms - line.start_ms) * index as i64 / letters as i64;
    split(WrittenLine { start_ms: line.start_ms, end_ms: cut, text: line.text[..at].trim().to_string() }, out);
    split(WrittenLine { start_ms: cut, end_ms: line.end_ms, text: line.text[at..].trim().to_string() }, out);
}

/// The loudness of each band over half a minute, as the model was taught it.
fn spectrogram(sound: &[f32], bands: usize) -> Vec<f32> {
    let bins = FFT / 2 + 1;
    let filters = filters(bands, bins);
    let mut padded = vec![0.0f32; FFT / 2 + FRAMES * HOP + FFT];
    let long = sound.len().min(FRAMES * HOP);
    padded[FFT / 2..FFT / 2 + long].copy_from_slice(&sound[..long]);
    for i in 0..FFT / 2 { padded[FFT / 2 - 1 - i] = sound.get(i + 1).copied().unwrap_or(0.0) }
    let window: Vec<f32> = (0..FFT).map(|i| 0.5 - 0.5 * (std::f32::consts::TAU * i as f32 / FFT as f32).cos()).collect();
    // Real and even, real and odd: half the length does for both.
    let half = FFT / 2;
    let turn = |bin: usize, i: usize| std::f64::consts::TAU * (bin * i % FFT) as f64 / FFT as f64;
    let cos: Vec<f32> = (0..bins).flat_map(|b| (0..=half).map(move |i| turn(b, i).cos() as f32)).collect();
    let sin: Vec<f32> = (0..bins).flat_map(|b| (0..=half).map(move |i| turn(b, i).sin() as f32)).collect();
    let mut out = vec![0.0f32; bands * FRAMES];
    let (mut even, mut odd) = (vec![0.0f32; half + 1], vec![0.0f32; half + 1]);
    let mut power = vec![0.0f32; bins];
    let mut top = f32::NEG_INFINITY;
    let sounding = (long / HOP + 2).min(FRAMES);
    for frame in 0..FRAMES {
        if frame < sounding {
            let at = &padded[frame * HOP..frame * HOP + FFT];
            for i in 0..=half {
                let (a, b) = (at[i] * window[i], if i == 0 || i == half { 0.0 } else { at[FFT - i] * window[FFT - i] });
                even[i] = a + b;
                odd[i] = a - b;
            }
            for bin in 0..bins {
                let c = &cos[bin * (half + 1)..(bin + 1) * (half + 1)];
                let s = &sin[bin * (half + 1)..(bin + 1) * (half + 1)];
                let re = dot(&even, c);
                let im = dot(&odd, s);
                power[bin] = re * re + im * im;
            }
        } else { power.fill(0.0) }
        for (band, (first, weights)) in filters.iter().enumerate() {
            let value = dot(&power[*first..first + weights.len()], weights).max(1e-10).log10();
            top = top.max(value);
            out[band * FRAMES + frame] = value;
        }
    }
    for value in &mut out { *value = (value.max(top - 8.0) + 4.0) / 4.0 }
    out
}

fn dot(a: &[f32], b: &[f32]) -> f32 {
    let mut lanes = [0.0f32; 8];
    let (x, y) = (a.chunks_exact(8), b.chunks_exact(8));
    let rest: f32 = x.remainder().iter().zip(y.remainder()).map(|(a, b)| a * b).sum();
    for (x, y) in x.zip(y) { for i in 0..8 { lanes[i] += x[i] * y[i] } }
    lanes.iter().sum::<f32>() + rest
}

/// Slaney's mel filters, each with the bin it starts at.
fn filters(bands: usize, bins: usize) -> Vec<(usize, Vec<f32>)> {
    let step = 200.0 / 3.0;
    let mel = |hz: f64| if hz < 1000.0 { hz / step } else { 15.0 + (hz / 1000.0).ln() / (6.4f64.ln() / 27.0) };
    let hz = |mel: f64| if mel < 15.0 { mel * step } else { 1000.0 * ((mel - 15.0) * (6.4f64.ln() / 27.0)).exp() };
    let top = mel(RATE as f64 / 2.0);
    let edges: Vec<f64> = (0..bands + 2).map(|i| hz(top * i as f64 / (bands + 1) as f64)).collect();
    (0..bands).map(|band| {
        let (low, mid, high) = (edges[band], edges[band + 1], edges[band + 2]);
        let weights: Vec<f32> = (0..bins).map(|bin| {
            let f = bin as f64 * RATE as f64 / FFT as f64;
            (((f - low) / (mid - low)).min((high - f) / (high - mid)).max(0.0) * 2.0 / (high - low)) as f32
        }).collect();
        let first = weights.iter().position(|w| *w > 0.0).unwrap_or(0);
        let last = weights.iter().rposition(|w| *w > 0.0).map_or(first, |i| i + 1);
        (first, weights[first..last].to_vec())
    }).collect()
}

/// Writes one song at a time for the host, which asks meanwhile how far it is.
#[derive(uniffi::Object, Default)]
pub struct SongWriter {
    stopped: AtomicBool,
    done: AtomicU32,
    lines: Mutex<Vec<WrittenLineRec>>,
    /// Where the work in the cloud stands: from, until, since when, and about
    /// how many seconds it takes. A service does not say how far it is.
    stage: Mutex<Option<(f64, f64, std::time::Instant, f64)>>,
    reading: AtomicBool,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct WrittenLineRec {
    pub start_ms: i64,
    pub end_ms: i64,
    pub text: String,
}

fn recs(lines: &[WrittenLine]) -> Vec<WrittenLineRec> {
    lines.iter().map(|l| WrittenLineRec { start_ms: l.start_ms, end_ms: l.end_ms, text: l.text.clone() }).collect()
}

#[uniffi::export]
impl SongWriter {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> { Default::default() }

    /// Blocks until the song is written, given up or stopped. `languages` are the
    /// listener's, by their two letters.
    #[allow(clippy::too_many_arguments)]
    pub fn write(
        &self, encoder: String, decoder: String, source: String, headers: std::collections::HashMap<String, String>,
        seconds: f64, from: f64, languages: Vec<String>,
    ) -> Result<Vec<WrittenLineRec>, crate::EngineError> {
        let began = std::time::Instant::now();
        let failed = crate::EngineError::LoadFailed;
        let writer = Writer::load(encoder.as_ref(), decoder.as_ref()).map_err(failed)?;
        let lines = writer.write(seconds, from, &languages, |start, long| {
            let pcm = crate::api::decode_region_pcm_impl(&source, start, long, &headers, Some(RATE as u32), true).ok()?;
            Some(pcm.pcm.chunks_exact(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect())
        }, |done, lines| {
            self.done.store((done * 1000.0) as u32, Ordering::Relaxed);
            *self.lines.lock().unwrap_or_else(|p| p.into_inner()) = recs(lines);
            !self.stopped.load(Ordering::Relaxed)
        }).map_err(failed)?;
        log::info!("lyrics written: {} lines in {:.1} s", lines.len(), began.elapsed().as_secs_f64());
        Ok(recs(&lines))
    }

    /// The same by a service in the cloud, and read over by another or the same
    /// one where `reads` names it.
    #[allow(clippy::too_many_arguments)]
    pub fn write_with(
        &self, hears: crate::cloud::AiService, reads: Option<crate::cloud::AiService>, title: String, artist: String,
        source: String, headers: std::collections::HashMap<String, String>, seconds: f64,
    ) -> Result<Vec<WrittenLineRec>, crate::cloud::AiError> {
        use crate::cloud::{sound_of, Caller, Named, Part};
        let began = std::time::Instant::now();
        let step = |until: f64, seconds: f64| {
            let from = self.progress();
            *self.stage.lock().unwrap_or_else(|p| p.into_inner()) = Some((from, until, std::time::Instant::now(), seconds));
        };
        step(0.1, 1.5);
        let sound = sound_of(&source, seconds, &headers, &self.stopped)?;
        let caller = Caller { stop: &self.stopped, base: None };
        let lines = caller.write(&hears, reads.as_ref(), &Named { title: &title, artist: &artist }, &sound, |lines, part| {
            *self.lines.lock().unwrap_or_else(|p| p.into_inner()) = recs(lines);
            match part {
                Part::Listening { until, seconds } => step(until, seconds),
                Part::Reading { seconds } => { self.reading.store(true, Ordering::Relaxed); step(1.0, seconds) }
            }
        })?;
        log::info!("lyrics written by {:?}, read by {:?}: {} lines in {:.1} s", hears.kind, reads.map(|r| r.kind), lines.len(), began.elapsed().as_secs_f64());
        Ok(recs(&lines))
    }

    pub fn progress(&self) -> f64 {
        match *self.stage.lock().unwrap_or_else(|p| p.into_inner()) {
            // Slower the longer it takes, and never there before it is.
            Some((from, until, since, seconds)) => from + (until - from) * (1.0 - (-1.5 * since.elapsed().as_secs_f64() / seconds).exp()),
            None => f64::from(self.done.load(Ordering::Relaxed)) / 1000.0,
        }
    }

    /// The song has been heard, and the words are being read over.
    pub fn reading(&self) -> bool { self.reading.load(Ordering::Relaxed) }

    pub fn so_far(&self) -> Vec<WrittenLineRec> { self.lines.lock().unwrap_or_else(|p| p.into_inner()).clone() }

    pub fn stop(&self) { self.stopped.store(true, Ordering::Relaxed) }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(start: i64, end: i64, text: &str) -> WrittenLine {
        WrittenLine { start_ms: start * 100, end_ms: end * 100, text: text.into() }
    }

    fn texts(lines: &[WrittenLine]) -> Vec<&str> { lines.iter().map(|l| l.text.as_str()).collect() }

    #[test]
    fn an_answer_goes_behind_the_line_it_answers() {
        let lines = [line(0, 20, "Mia mia mia mi amor"), line(21, 28, "mi amor"), line(40, 60, "Te vreau lângă mine"), line(90, 99, "mine")];
        assert_eq!(texts(&finished(&[], &lines)), ["Mia mia mia mi amor (mi amor)", "Te vreau lângă mine", "mine"]);
    }

    #[test]
    fn a_word_that_answers_every_line_is_another_voice() {
        let said = ["Du warst mal drei Tage wach, verdächtig", "Auf deinen Partys nur Krach, verdächtig!",
            "Du bist nicht auf Facebook, verdächtig", "Arbeitest nicht auf Hochdruck, verdächtig", "Und schläfst nie, sagst du"];
        let lines: Vec<_> = said.iter().enumerate().map(|(i, t)| line(i as i64 * 40, i as i64 * 40 + 30, t)).collect();
        let out = finished(&[], &lines);
        assert_eq!(out[1].text, "Auf deinen Partys nur Krach (verdächtig)");
        assert_eq!(out[4].text, said[4]);
    }

    #[test]
    fn a_long_line_is_broken_where_it_breathes() {
        let out = finished(&[], &[line(0, 100, "I wanna get lost at any cost, as long as I can find my way again")]);
        assert_eq!(texts(&out), ["I wanna get lost at any cost,", "as long as I can find my way again"]);
        assert_eq!(out[0].end_ms, out[1].start_ms);
    }

    #[test]
    fn saying_the_same_over_and_over_is_noticed() {
        assert!(stuck(&[5, 6, 7].repeat(5)));
        assert!(!stuck(&[5, 6, 7, 8, 5, 6, 7, 9]));
    }

    #[test]
    fn a_window_begins_with_a_time_and_times_go_up() {
        let times = 50_364;
        let mut row = vec![0.0f32; times + 1501];
        constrain(&mut row, &[], times, true);
        assert!(row[..times].iter().all(|v| !v.is_finite()) && row[times].is_finite());
        let mut row = vec![0.0f32; times + 1501];
        constrain(&mut row, &[times + 10, 300, times + 50], times, false);
        assert!(!row[300].is_finite() && row[END].is_finite() && !row[times + 49].is_finite() && row[times + 50].is_finite());
    }

    #[test]
    fn a_pure_tone_lights_its_own_band() {
        let sound: Vec<f32> = (0..RATE).map(|i| (std::f32::consts::TAU * 1000.0 * i as f32 / RATE as f32).sin()).collect();
        let mel = spectrogram(&sound, 80);
        let at = |band: usize| mel[band * FRAMES + 50];
        let top = (0..80).max_by(|&a, &b| at(a).total_cmp(&at(b))).unwrap();
        // 1 kHz is 15 of 45.2 mels, and the bands divide those evenly.
        assert!((26..=28).contains(&top), "{top}");
    }

    #[test]
    fn tokens_are_spelled_out() {
        assert_eq!(text_of(&[15947]), "Hello");
    }
}
