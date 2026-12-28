//! Hears how much each moment of a song sounds like each letter of its lyric.
//!
//! Meta's Omnilingual ASR CTC 300M v2 (Apache-2.0), run by the engine that also
//! hears beats and voices. On the iPhone Core ML does this part; what is made of
//! the answer is the same on both, in [`crate::lyric_fit`]. The model comes from
//! scripts/lyrics-ear in three parts, run one after the other, so that a window
//! of half a minute takes a phone some 200 MB and not a gigabyte.

use std::path::Path;

use rten::Model;
use rten_tensor::prelude::*;
use rten_tensor::NdTensor;

/// Samples to a frame, and how many one frame is made from.
const HOP: usize = 320;
const REACH: usize = 400;
/// Frames whose sound goes through the first layers at once.
const PIECE: usize = 150;

pub struct Ear {
    model: Model,
    sound: rten::NodeId,
    heard: rten::NodeId,
    said: rten::NodeId,
    columns: rten::NodeId,
    letters: rten::NodeId,
    alphabet: Vec<String>,
}

impl Ear {
    pub fn load(path: &Path) -> Result<Self, String> {
        // SAFETY: the file was verified, and is replaced by renaming, never
        // written to in place.
        let model = unsafe { Model::load_mmap(path) }.map_err(|e| format!("{}: {e}", path.display()))?;
        let id = |name: &str| model.node_id(name).map_err(|e| e.to_string());
        let (sound, heard, said, columns, letters) = (id("sound")?, id("heard")?, id("said")?, id("columns")?, id("letters")?);
        let names = model.run(vec![], &[id("alphabet")?], None).map_err(|e| e.to_string())?;
        let names = names.first().and_then(|n| n.as_tensor_view::<i32>()).ok_or("no alphabet")?;
        let names: String = names.iter().filter_map(|&c| char::from_u32(c as u32)).collect();
        Ok(Self { sound, heard, said, columns, letters, alphabet: names.split('\n').map(String::from).collect(), model })
    }

    pub fn alphabet(&self) -> &[String] { &self.alphabet }

    /// For each of `frames` frames after the first `skipped`, how much it sounds
    /// like each of `columns`: a letter in all its ways of being written, of
    /// which the likeliest counts. Row by row. `stop` is asked between parts.
    pub fn hear(
        &self, sound: &[f32], columns: &[Vec<u32>], skipped: usize, frames: usize, options: impl Fn() -> rten::RunOptions,
        stop: impl Fn() -> bool,
    ) -> Result<Option<Vec<f32>>, String> {
        let whole = if sound.len() < REACH { 0 } else { (sound.len() - REACH) / HOP + 1 };
        if skipped + frames > whole || columns.is_empty() { return Err("too short".into()) }
        let mean = sound.iter().sum::<f32>() / sound.len() as f32;
        let power = sound.iter().map(|v| (v - mean) * (v - mean)).sum::<f32>() / sound.len() as f32;
        let scale = 1.0 / (power.sqrt() + 1e-5);
        let run = |inputs: Vec<(rten::NodeId, rten::ValueOrView)>, out| {
            crate::analyzer::models::paced(|| self.model.run(inputs, &[out], Some(options()))).map_err(|e| e.to_string())
                .and_then(|mut out| out.pop().ok_or_else(|| "no answer".into()))
        };
        // No frame reaches past its own samples, so a piece at a time is exact.
        let mut heard: Vec<f32> = Vec::with_capacity(whole * 512);
        for first in (0..whole).step_by(PIECE) {
            if stop() { return Ok(None) }
            let count = PIECE.min(whole - first);
            let piece: Vec<f32> = sound[first * HOP..(first + count - 1) * HOP + REACH].iter().map(|v| (v - mean) * scale).collect();
            let piece = NdTensor::from_data([1, 1, piece.len()], piece);
            let out = run(vec![(self.sound, piece.view().into())], self.heard)?;
            heard.extend(out.as_tensor_view::<f32>().ok_or("heard")?.iter());
        }
        let width = heard.len() / whole;
        let heard = NdTensor::from_data([1, whole, width], heard);
        if stop() { return Ok(None) }
        let said = run(vec![(self.heard, heard.into())], self.said)?;
        let said = said.as_tensor_view::<f32>().ok_or("said")?;
        let width = said.size(2);
        let part: Vec<f32> = said.slice((0, skipped..skipped + frames)).iter().copied().collect();
        let part = NdTensor::from_data([1, frames, width], part);
        let asked: Vec<i32> = columns.iter().flatten().map(|c| *c as i32).collect();
        if asked.iter().any(|&c| c as usize >= self.alphabet.len()) { return Err("no such letter".into()) }
        let asked = NdTensor::from_data([asked.len()], asked);
        let letters = run(vec![(self.said, part.into()), (self.columns, asked.view().into())], self.letters)?;
        let letters = letters.as_tensor_view::<f32>().ok_or("letters")?.to_vec();
        let mut out = Vec::with_capacity(frames * columns.len());
        for row in letters.chunks_exact(asked.len()) {
            let mut at = 0;
            for same in columns {
                out.push(row[at..at + same.len()].iter().copied().fold(f32::NEG_INFINITY, f32::max));
                at += same.len();
            }
        }
        Ok(Some(out))
    }
}

/// The ear as the host holds it: let go of when nobody has asked for a while.
#[derive(uniffi::Object)]
pub struct LyricEar {
    ear: Ear,
    stopped: std::sync::atomic::AtomicU64,
}

#[uniffi::export]
impl LyricEar {
    #[uniffi::constructor]
    pub fn open(model: String) -> Result<std::sync::Arc<Self>, crate::EngineError> {
        let ear = Ear::load(model.as_ref()).map_err(crate::EngineError::LoadFailed)?;
        Ok(std::sync::Arc::new(Self { ear, stopped: Default::default() }))
    }

    pub fn alphabet(&self) -> Vec<String> { self.ear.alphabet().to_vec() }

    /// `sound` is mono at the rate the model hears at, as little-endian f32, and
    /// so is the answer: a row for each frame, a column for each letter. Nothing
    /// is said when it was stopped or could not be done. `gently` is for what
    /// nobody waits for.
    pub fn hear(&self, sound: Vec<u8>, columns: Vec<Vec<u32>>, skipped: u32, frames: u32, gently: bool) -> Option<Vec<u8>> {
        let turn = self.stopped.load(std::sync::atomic::Ordering::Relaxed);
        let samples: Vec<f32> = sound.chunks_exact(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect();
        drop(sound);
        let heard = self.ear.hear(&samples, &columns, skipped as usize, frames as usize, || options(gently),
            || self.stopped.load(std::sync::atomic::Ordering::Relaxed) != turn);
        match heard {
            Ok(values) => values.map(|values| values.iter().flat_map(|v| v.to_le_bytes()).collect()),
            Err(why) => { log::warn!("word timing: {why}"); None }
        }
    }

    /// Whatever is being heard is no longer wanted.
    pub fn stop(&self) { self.stopped.fetch_add(1, std::sync::atomic::Ordering::Relaxed); }
}

/// The fast cores for words somebody is waiting for, a pair of threads that give
/// way to everything else for the rest.
fn options(gently: bool) -> rten::RunOptions {
    use std::sync::{Arc, OnceLock};
    static SOON: OnceLock<Arc<rten::ThreadPool>> = OnceLock::new();
    static LATER: OnceLock<Arc<rten::ThreadPool>> = OnceLock::new();
    let made = |threads: usize, class: fn()| {
        let threads = std::thread::available_parallelism().map_or(1, |n| n.get()).div_ceil(2).clamp(1, threads);
        let pool = rten::ThreadPool::with_num_threads(threads);
        pool.run(|| { rayon::broadcast(|_| class()); });
        Arc::new(pool)
    };
    let pool = if gently { LATER.get_or_init(|| made(2, crate::qos::settle_current_thread)) } else { SOON.get_or_init(|| made(4, crate::qos::hurry_current_thread)) };
    rten::RunOptions::default().with_thread_pool(Some(pool.clone()))
}
