//! Mixer (spec §3.1): cpal output + gapless/crossfade mixing.
//!
//! Foundation decision (milestone-4 spike, spec §3.4): **hand-rolled blending,
//! not oddio.** oddio's last release was 2023-10; the scoped fallback needed no
//! downstream changes, and per-voice sample blending in the render loop gives
//! exact control over the equal-power curve and the per-stream DSP stages the
//! spec requires ahead of the blend. Two voices, roles swapping at every
//! transition — the same topology as upstream's active/standby ExoPlayer pair.
//!
//! The transition execution loop is the Rust port of upstream
//! `CrossfadeController`'s decisions: equal-power sin/cos gain pair, 30 ms
//! fade cadence (rendered per chunk here, finer than upstream's tick), the
//! four `TransitionStyle` filter rides with upstream's verbatim constants,
//! arm-lead/timeout, and the 120 ms bail ramp.

mod bridge;
mod commands;
mod curves;
mod deck;
mod fx;
pub(crate) mod mixview;
pub(crate) mod preview;
mod render;
mod state;
mod swap_alignment;
mod transition;
mod types;
mod voice;

#[cfg(test)]
mod tests;

pub(crate) use curves::MAX_DUCK_DEPTH;
pub use mixview::blend_gains;
pub use deck::{
    loudness_gain, DeckLoudness, MAX_LOUDNESS_GAIN_DB, MAX_LOUDNESS_GAIN_DB_DYNAMIC,
    MAX_TRANSITION_BOOST_DB, MAX_TRANSITION_MATCH_DB, MIN_LOUDNESS_GAIN_DB,
};
pub use state::{MixStateCell, MixStateSnapshot, NerdSnapshot};
pub(crate) use types::{LOOPMIX_LOOP_BARS, LOOPMIX_LOOP_LENGTHS, LOOPMIX_ENTER_BARS, LOOPMIX_EXIT_BARS, LOOPMIX_SETTLE_BARS, LOOPMIX_MAX_BPM_PER_BAR, LOOPMIX_MIN_RAMP_BARS, LOOPMIX_MAX_RAMP_BARS, LOOPMIX_MAX_SUNG_SHARE, LOOPMIX_MAX_SUNG_RUN_SEC, LOOPMIX_MIN_MASK_COVERAGE, LOOPMIX_MIN_LOUDNESS, LOOPMIX_SILENT_RMS, LOOPMIX_OUT_SEARCH_SEC, LOOPMIX_IN_SEARCH_SEC, LOOPMIX_HANDOVER_SEC, LOOPMIX_BASS_CUT_DB, LOOPMIX_HIGH_PASS_FROM_HZ, LOOPMIX_HIGH_PASS_TO_HZ, LoopMixCheck, LoopMixPick, LoopMixPlan, LoopMixClock, LoopMixSide};
pub use types::{
    Command, EngineEvents, QueuedTrack, TrackInfo, TrackSource, TransitionPlan, TransitionStyle,
};

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use crossbeam_channel::Receiver;
use rtrb::Producer;

use crate::eq::EqualizerProcessor;
use crate::sing::SingProcessor;
use crate::sound::{Clarity, ClarityTuning, LoudnessMatch, LoudnessMode, Protector, SoundMode};

use commands::handle_command;
use render::render_available;
use state::{MixerState, Phase, SwapProbe};
use voice::Voice;

const AUTOMIX_SAFETY_PREFIX: &str = "safety:";

fn automix_plan_winner(plan: &TransitionPlan) -> Option<&'static str> {
    if plan.reason.starts_with("skip-mix:") {
        None
    } else if plan.reason.starts_with(AUTOMIX_SAFETY_PREFIX) {
        Some("safety")
    } else if plan.fade_seconds > 0.0 || !plan.reason.is_empty() {
        Some("analyzed")
    } else {
        None
    }
}

pub(crate) struct AutomixWinnerRecord<'a> {
    pub(crate) winner: &'static str,
    pub(crate) style: &'static str,
    pub(crate) reason: &'a str,
    pub(crate) snap_error_seconds: Option<f64>,
}

pub(crate) fn automix_winner_record(
    plan: &TransitionPlan,
    snap_error_seconds: Option<f64>,
) -> Option<AutomixWinnerRecord<'_>> {
    Some(AutomixWinnerRecord {
        winner: automix_plan_winner(plan)?,
        style: plan.style.telemetry_name(),
        reason: plan
            .reason
            .strip_prefix(AUTOMIX_SAFETY_PREFIX)
            .unwrap_or(&plan.reason)
            .trim(),
        snap_error_seconds,
    })
}

fn accepts_analyzed_plan(phase: Phase, swap: bool) -> bool {
    phase == Phase::Arming && !swap
}

/// How long a technique's window is at `beat_seconds`, for the planner.
pub fn technique_window_seconds(style: TransitionStyle, beat_seconds: f64) -> Option<f64> {
    fx::window_seconds(style, beat_seconds)
}

/// The phrase-aware technique window used during AutoMix planning.
pub fn technique_window_seconds_for_phrase(
    style: TransitionStyle,
    beat_seconds: f64,
    phrase_bars: u32,
) -> Option<f64> {
    fx::window_seconds_for_phrase(style, beat_seconds, phrase_bars)
}

const BAIL_MS: u64 = 120;
const ARM_LEAD_MS: u64 = 4_000;
const ARM_TIMEOUT_MS: u64 = 12_000;
/// The mix view's context either side of a blend, as a fraction of it
/// (upstream `MIX_VIEW_CONTEXT`).
pub(crate) const MIX_VIEW_CONTEXT: f64 = 0.24;
/// Extra seconds either side of the context the waveform decode covers, so a
/// plan that shifts slightly before it arms still has its picture
/// (upstream `MIX_PREFETCH_PAD_SECONDS`).
pub(crate) const MIX_PREFETCH_PAD_SECONDS: f64 = 3.0;
/// Points in each fader curve the mix view draws (upstream
/// `MIX_VIEW_FADER_POINTS`).
pub(crate) const MIX_VIEW_FADER_POINTS: usize = 64;
/// Leave this much of the incoming track after a cue so a mix-in cannot
/// land in the outro (upstream `MIN_INCOMING_CLEARANCE_SECONDS`).
const MIN_INCOMING_CLEARANCE_S: f64 = 5.0;
/// Longest mix-in the mixer will open a track at, in seconds and as a fraction
/// of its duration. The planner owns the decision (`analyzer::plan`) and keeps
/// every cue inside [`max_mix_in_depth`]; the mixer restates it, so a plan that
/// somehow arrives too deep is caught before it reaches `seek_seconds`.
///
/// The seconds leave room for a record to be entered where it really begins,
/// which can be most of a minute in (`analyzer::plan::seam`), and the fraction
/// keeps a short one from losing a real share of itself.
const MAX_MIX_IN_SECONDS: f64 = 80.0;
const MAX_MIX_IN_FRACTION: f64 = 0.35;

/// The deepest a planned mix-in may open a track of `duration` seconds.
pub(crate) fn max_mix_in_depth(duration: f64) -> f64 {
    if duration > 0.0 {
        MAX_MIX_IN_SECONDS.min(duration * MAX_MIX_IN_FRACTION)
    } else {
        MAX_MIX_IN_SECONDS
    }
}
/// Upstream `swapCurrentToVersion`'s `swapCrossfadeMs` — the equal-power
/// crossfade a same-track source swap (quality upgrade, alternate version)
/// runs over. Long enough to hide a decoder swap, short enough that a
/// same-timeline blend never reads as an edit.
const SWAP_CROSSFADE_MS: f64 = 550.0;
/// How much of an armed incoming to decode before the blend, so its decoder,
/// resampler and handoff stretch are already primed when its first sample is
/// due. The arm happens seconds ahead of the fade; doing the cold decode here
/// moves that cost off the audible path.
const NORMAL_PREROLL_SECONDS: f64 = 0.5;

/// Prime an armed incoming's decoder and buffer without emitting a sample.
fn prime_voice(voice: &mut Voice, device_rate: u32) {
    let frames = (NORMAL_PREROLL_SECONDS * device_rate as f64)
        .round()
        .max(1.0) as usize;
    voice.prime_for_fade(frames, device_rate);
}

/// A mixer with nothing loaded, at the engine's neutral settings.
#[allow(clippy::too_many_arguments)]
fn idle_state(
    device_rate: u32,
    buffered_frames: Arc<AtomicU64>,
    position_ms: Arc<AtomicU64>,
    duration_ms: Arc<AtomicU64>,
    events: Arc<dyn EngineEvents>,
    flush_ring: Arc<AtomicBool>,
    bail_flush: Arc<AtomicBool>,
    nerd: Arc<Mutex<NerdSnapshot>>,
    mix_cell: Arc<MixStateCell>,
) -> MixerState {
    MixerState {
        current: None,
        incoming: None,
        pending_next: None,
        warned_no_duration: false,
        transition: None,
        retiring: Vec::new(),
        render_scratch: Vec::new(),
        voice_output_scratch: Vec::new(),
        effect_dry_scratch: Vec::new(),
        retiring_scratch: Vec::new(),
        playing: false,
        bit_perfect: false,
        volume: 1.0,
        sleep_gain: 1.0,
        hold_end: false,
        crossfade_window_s: 0.0,
        spatial_enabled: false,
        head_yaw: 0.0,
        device_rate,
        buffered_frames,
        position_ms,
        duration_ms,
        events,
        state: crate::PlaybackState::Stopped,
        flush_ring,
        bail_flush,
        playback_speed: 1.0,
        pitch_semitones: 0.0,
        skip_silence: false,
        // The mixer blends to interleaved stereo, so the equaliser is a single
        // stereo instance on the mixed stream.
        eq: EqualizerProcessor::new(device_rate, 2),
        sound_mode: SoundMode::Transparent,
        clarity_tuning: ClarityTuning::default(),
        clarity: Clarity::new(device_rate),
        loudness_match: LoudnessMatch::new(device_rate),
        protector: Protector::new(device_rate),
        sing: SingProcessor::new(device_rate),
        karaoke_enabled: false,
        karaoke_levels: [1.0; 4],
        pipeline_tail_frames: 0,
        output_generation: 0,
        queue_target_ms: 250,
        rendered_chunks: 0,
        underrun_counter: None,
        observed_underruns: 0,
        nerd,
        last_diagnostic_signature: None,
        last_diagnostic_publish: None,
        // The low-level engine starts neutral; the app restores its policy.
        loudness_enabled: false,
        loudness_mode: LoudnessMode::Off,
        swap_probe: SwapProbe::default(),
        mix_cell,
    }
}

#[allow(clippy::too_many_arguments)]
/// Sends the mixer its commands, and wakes it for each.
#[derive(Clone)]
pub struct CommandSender {
    commands: crossbeam_channel::Sender<Command>,
    mixer: Arc<std::sync::OnceLock<std::thread::Thread>>,
}

impl CommandSender {
    pub fn new(commands: crossbeam_channel::Sender<Command>) -> Self {
        Self { commands, mixer: Arc::default() }
    }

    /// The thread [`run_mixer`] runs on, once it does.
    pub fn wakes(&self, mixer: &std::thread::Thread) {
        let _ = self.mixer.set(mixer.clone());
        mixer.unpark();
    }

    pub fn send(&self, command: Command) -> Result<(), crossbeam_channel::SendError<Command>> {
        self.commands.send(command)?;
        if let Some(mixer) = self.mixer.get() { mixer.unpark() }
        Ok(())
    }
}

/// The mixer thread entry: owns voices + the ring producer.
pub fn run_mixer(
    commands: Receiver<Command>,
    mut ring: Producer<f32>,
    buffered_frames: Arc<AtomicU64>,
    position_ms: Arc<AtomicU64>,
    duration_ms: Arc<AtomicU64>,
    device_rate: u32,
    events: Arc<dyn EngineEvents>,
    shutdown: Arc<AtomicBool>,
    flush_ring: Arc<AtomicBool>,
    bail_flush: Arc<AtomicBool>,
    nerd: Arc<Mutex<NerdSnapshot>>,
    mix_cell: Arc<MixStateCell>,
) {
    let mut state = idle_state(
        device_rate, buffered_frames, position_ms, duration_ms, events, flush_ring, bail_flush, nerd, mix_cell,
    );

    loop {
        if shutdown.load(Ordering::Relaxed) {
            return;
        }

        // Drain commands.
        while let Ok(cmd) = commands.try_recv() {
            if shutdown.load(Ordering::Acquire) {
                return;
            }
            handle_command(&mut state, cmd, &mut ring);
        }

        if let Some(counter) = &state.underrun_counter {
            let count = counter.load(Ordering::Relaxed);
            if count > state.observed_underruns {
                state.queue_target_ms = (state.queue_target_ms + 60).min(1000);
                crate::diagnostics::technical_event(format!(
                    "output underruns={} queue_target_ms={}",
                    count, state.queue_target_ms
                ));
                state.observed_underruns = count;
            }
        }
        let mut worked = false;
        if state.playing {
            let before = state.rendered_chunks;
            render_available(&mut state, &mut ring);
            worked = state.rendered_chunks != before;
        }
        // The blend reading is published at rest too: a paused blend is still
        // running, and the mix view reads it while paused.
        state.publish_heard();
        state.publish_mix_state();
        if let Some(rest) = rest_for(&state, worked) {
            // Not on the channel: that tries again and again before it sleeps.
            // [`CommandSender`] ends the rest.
            std::thread::park_timeout(rest);
        }
    }
}

/// How long the mixer may sleep now, or not at all. A command wakes it.
///
/// It used to look every 4 ms whether the device had taken anything, and every
/// 20 ms with the song paused: 250 times a second for as long as music played,
/// which keeps a phone's processor from ever going to rest. With nothing due it
/// now sleeps until half of what is queued has been heard, and then fills the
/// queue again in one go.
fn rest_for(state: &MixerState, worked: bool) -> Option<Duration> {
    let soon = Duration::from_millis(4);
    // Without an output of its own whoever drains the ring sets the pace.
    let outputs = state.underrun_counter.is_some();
    if !state.playing {
        return Some(Duration::from_millis(if outputs { 250 } else { 20 }));
    }
    let rate = state.device_rate.max(1) as u64;
    let buffered = state.buffered_frames.load(Ordering::Relaxed);
    let target = rate * state.queue_target_ms / 1000;
    if state.flush_ring.load(Ordering::Acquire) || state.bail_flush.load(Ordering::Acquire) {
        return Some(soon);
    }
    if buffered < target {
        // Nothing came of it: a stream still on its way, or the end of the last
        // song playing out.
        return if worked { None } else if outputs { Some(Duration::from_millis(10)) } else { Some(soon) };
    }
    // Voices on their way out are faded by the clock, not by what is rendered.
    if !outputs || !state.retiring.is_empty() {
        return Some(soon);
    }
    let spare = (buffered - target / 2) * 1000 / rate;
    // A mix is placed and faded by the frames rendered, so it needs no more
    // than any other music. Only the picture that goes with it is told where
    // the beat is from here.
    let blending = state.transition.as_ref().is_some_and(|t| t.phase == Phase::Fading);
    Some(Duration::from_millis(spare.clamp(4, if blending { 30 } else { 150 })))
}
