//! The lines of a lyric that is written down from a song nobody has one for.
//!
//! [`crate::cloud`] has a service listen to it. Here its answer becomes lines as
//! they are read on a screen, and here is what the host asks about the work.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;

pub(crate) const RATE: usize = 16_000;
/// A line is broken where it is longer than this many letters.
pub(crate) const LINE_LETTERS: usize = 44;

#[derive(Clone, Debug, PartialEq)]
pub struct WrittenLine {
    pub start_ms: i64,
    pub end_ms: i64,
    pub text: String,
}

/// Sentences that models have learned from the ends of videos, and write into
/// silence.
pub(crate) fn said_of_music(text: &str) -> bool {
    let plain = text.to_lowercase();
    ["♪", "subtitle", "amara.org", "thanks for watching", "thank you for watching", "untertitel", "subtitr", "sous-titr", "legendas"]
        .iter().any(|mark| plain.contains(mark))
        || ["music", "musik", "musique", "musica", "música", "muzică", "muzica", "applause"].contains(&bare(&plain))
        || plain.starts_with('[') && plain.ends_with(']') || plain.starts_with('*') && plain.ends_with('*')
}

/// Lines as they are read on a screen, with the second voice in brackets behind
/// the line it answers, which is how a lyric says so.
pub(crate) fn finished(lines: &[WrittenLine]) -> Vec<WrittenLine> {
    let mut lines = lines.to_vec();
    refrain(&mut lines);
    let mut out: Vec<WrittenLine> = Vec::new();
    for line in lines {
        if let Some(last) = out.last_mut().filter(|last| echoes(last, &line)) {
            last.text = format!("{} ({})", last.text, bare(&line.text));
            last.end_ms = last.end_ms.max(line.end_ms);
        } else { split(line, &mut out) }
    }
    polished(out)
}

/// With a capital at the beginning of every line, and of a second voice that
/// stands behind it.
pub(crate) fn polished(mut lines: Vec<WrittenLine>) -> Vec<WrittenLine> {
    for line in &mut lines {
        let mut begins = true;
        line.text = line.text.chars().map(|c| {
            if c == '(' { begins = true }
            // What begins with a number begins with that.
            let large = if begins && c.is_alphanumeric() { begins = false; c.to_uppercase().next().filter(|_| c.to_uppercase().count() == 1) } else { None };
            large.unwrap_or(c)
        }).collect();
    }
    lines
}

/// What a second voice calls out behind a line.
const CALLS: &[&str] = &["oh", "ooh", "oooh", "ohh", "uh", "uuh", "ah", "aah", "hey", "heey", "hei", "ey", "ay", "ayy", "yeah", "yea", "ye", "woah", "whoa",
    "wow", "hai", "haide", "ia", "iia", "of", "opa", "hopa", "na", "la", "da", "mm", "mmm", "hmm", "huh", "brr", "skrt", "wo", "o", "eh", "ha"];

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
    let calls = said.len() >= 3 && again.len() <= 4 && again.iter().all(|w| CALLS.contains(&w.as_str()));
    !again.is_empty() && again.len() < said.len()
        && (calls || again.len() <= 3 && said.windows(again.len()).any(|w| w == &again[..]))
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

/// Writes one song at a time for the host, which asks meanwhile how far it is.
#[derive(uniffi::Object, Default)]
pub struct SongWriter {
    stopped: AtomicBool,
    lines: Mutex<Vec<WrittenLineRec>>,
    /// Where the work stands: from, until, since when, and about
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

    /// Blocks until the song is written, given up or stopped: by a service that
    /// listens, and read over by another or the same one where `reads` names it.
    #[allow(clippy::too_many_arguments)]
    pub fn write(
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
            None => 0.0,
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
        assert_eq!(texts(&finished(&lines)), ["Mia mia mia mi amor (Mi amor)", "Te vreau lângă mine", "Mine"]);
        let calls = [line(0, 20, "că viața mea e la tine"), line(21, 25, "hei, hei"), line(30, 40, "„și mor de dor"), line(60, 65, "wow"), line(80, 90, "2 inimi (și una)")];
        assert_eq!(texts(&finished(&calls)), ["Că viața mea e la tine (Hei, hei)", "„Și mor de dor", "Wow", "2 inimi (Și una)"]);
    }

    #[test]
    fn a_word_that_answers_every_line_is_another_voice() {
        let said = ["Du warst mal drei Tage wach, verdächtig", "Auf deinen Partys nur Krach, verdächtig!",
            "Du bist nicht auf Facebook, verdächtig", "Arbeitest nicht auf Hochdruck, verdächtig", "Und schläfst nie, sagst du"];
        let lines: Vec<_> = said.iter().enumerate().map(|(i, t)| line(i as i64 * 40, i as i64 * 40 + 30, t)).collect();
        let out = finished(&lines);
        assert_eq!(out[1].text, "Auf deinen Partys nur Krach (Verdächtig)");
        assert_eq!(out[4].text, said[4]);
    }

    #[test]
    fn a_long_line_is_broken_where_it_breathes() {
        let out = finished(&[line(0, 100, "I wanna get lost at any cost, as long as I can find my way again")]);
        assert_eq!(texts(&out), ["I wanna get lost at any cost,", "As long as I can find my way again"]);
        assert_eq!(out[0].end_ms, out[1].start_ms);
    }
}
