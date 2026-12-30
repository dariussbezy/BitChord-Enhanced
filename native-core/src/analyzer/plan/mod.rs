//! Compact port of upstream `TransitionPolicy` + `planTransition` for a pair of files.

mod analysis;
mod bridge;
mod cache;
mod choose;
mod cue;
mod edges;
pub(crate) mod facts;
mod key;
mod mix_out;
mod seam;
mod technique;
mod vocal_overlap;
mod voices;
mod wsola;

#[cfg(test)]
mod tests;

pub(crate) use cache::clear_analysis_cache;
pub use cache::{last_analysis_sources, next_energy_dip, seed_analysis_overlay, seed_sung_lines, AnalysisOverlay};
pub use cue::{last_transition_edges, TransitionEdges};
pub(crate) use cache::{cached_analysis_info, cached_beat_at, CachedAnalysisInfo};

/// A key as the analyzer spells it ("F minor") as a Camelot code ("4A") —
/// upstream `MixViewPopup.camelotOf`'s wheel number and ring, against the
/// pitch-class tables the planner already uses. `None` for a key it cannot
/// read.
pub(crate) fn camelot_code(key: &str) -> Option<String> {
    let (number, minor) = key::camelot(key)?;
    Some(format!("{}{}", number, if minor { "A" } else { "B" }))
}

use std::sync::atomic::{AtomicBool, Ordering};

use super::audio_analysis;
use super::beat;
use super::resample;
use super::vocal;
use crate::mixer::{TransitionPlan, TransitionStyle};

use analysis::Analysis;
use cache::{analyze_cached, last_sources, with_lyric};
use choose::plan_from_with_phrase_bars;
use cue::{bound_cue, record_transition_edges};
use edges::respect_music_edges;
use mix_out::resolve_mix_out_anchor;
use vocal_overlap::vocal_activity_between;
use wsola::phrase_switch;

const MIN_BEATMATCH_CONFIDENCE: f64 = 0.55;
const MIN_DJ_CONFIDENCE: f64 = 0.2;
const MIN_BPM: f64 = 40.0;
const MAX_BPM: f64 = 220.0;
/// How far apart two tempos may be and still count as the same beat.
const MAX_STRETCH_DEVIATION: f64 = 0.04;
/// How far the incoming may be **slowed** onto the outgoing's beat. It is never
/// sped up: a song playing faster than itself is the one thing a listener
/// always hears as wrong. The band is this narrow because the walk back to the
/// record's own tempo is a speed-up of the same size. A pair outside it plays
/// both records at their own tempo, under a shorter filter blend.
const MAX_BEATMATCH_STRETCH: f64 = 0.02;
/// A LoopMix holds two loops together for bars on end while the incoming walks
/// home, so its records have to agree closer still.
const MAX_LOOPMIX_STRETCH: f64 = 0.01;
pub(super) const VOCAL_ACTIVE_THRESHOLD: f64 = 0.6;
const FILTER_SWEEP: f64 = 1.0;
const AUTO_TRANSITION_MAX_BEATS: f64 = 16.0;
const AUTO_TRANSITION_MAX_SECONDS: f64 = 12.0;
/// F's bridged transition may run longer than an ordinary one: the owner wants
/// long, natural overlaps, and the 12 s ceiling was upstream's choice rather
/// than a listening result. The base fade still respects 12 s; only the bridge
/// may take the total to this.
const MAX_BRIDGED_SECONDS: f64 = 16.0;
const AUTO_MIN_SECONDS: f64 = 4.0;
const AUTO_FAST_TRACK_MIN_SECONDS: f64 = 6.0;
/// Upstream `AUTO_FALLBACK_SECONDS` — the fade used when no analysis landed.
const AUTO_FALLBACK_SECONDS: f64 = 8.0;
/// Upstream `MIN_SMART_DURATION_SECONDS` — a track shorter than this gets a
/// plain crossfade rather than a smart transition.
const MIN_SMART_DURATION_SECONDS: f64 = 45.0;
/// Upstream `TrackAnalyzer.MIN_DECODED_FRACTION` — how much of the container's
/// stated duration must actually decode before the whole-track pass is trusted.
///
/// Not 1.0: a decoder legitimately comes up a frame or two short of the
/// container's rounding, and refusing over that would refuse everything. Not
/// lower either: the failure this catches is a still-downloading file, and the
/// cost of trusting one is a mix-out anchor placed where the bytes ran out.
const MIN_DECODED_FRACTION: f64 = 0.95;
/// Pickup inside this margin of the end is the outro, not a mix-in
/// (upstream `incomingCuePoint`: `pickup < duration - 10`).
const MIX_IN_END_MARGIN_SECONDS: f64 = 10.0;
/// How deep a mix-in may reach, in seconds, in beats, and as a fraction of the
/// incoming track.
///
/// A DJ enters the next record at the top of its own intro. Each bound exists
/// for a different track:
///
/// * `MAX_CUE_SECONDS` is the one that normally bites — four bars is about 7 s
///   at 140 BPM, so anything past that is a skip, not a mix-in.
/// * `MAX_CUE_BEATS` stops a slow track turning 16 beats into half a minute,
///   which is what the seconds bound would otherwise allow at 40 BPM.
/// * `MAX_CUE_FRACTION` is a floor under both, for short material: 6 % of a
///   one-minute clip is 3.6 s, and an 8 s skip there is 13 % of the record. It
///   never binds above about 133 s, where the seconds bound takes over.
const MAX_CUE_SECONDS: f64 = 8.0;
const MAX_CUE_BEATS: f64 = 16.0;
const MAX_CUE_FRACTION: f64 = 0.06;
/// A long intro is entered later than its top: this many bars before the voice
/// or the beat arrives, so the next record gets going while the last one is
/// still leaving rather than after half a minute of intro.
const LEAD_IN_BARS: usize = 8;
/// The shorter lead, for an intro whose earlier bars are close to silent and
/// for one that cannot spare eight.
const SHORT_LEAD_IN_BARS: usize = 4;
/// The lead is never shorter than this, or the blend would run past the voice.
const MIN_LEAD_IN_SECONDS: f64 = 7.0;
/// Eight bars of a slow record are half a minute; past this it gets the four.
const MAX_LEAD_IN_SECONDS: f64 = 20.0;
/// Skipping less than this much intro is not worth leaving the top for.
const MIN_INTRO_SKIP_SECONDS: f64 = 4.0;
/// The furthest into a record a mix-in starts because of its intro. The vocal
/// model listens to the first 22 s, so everything skipped is known to be
/// unsung rather than guessed at.
const MAX_INTRO_SKIP_SECONDS: f64 = 22.0;
/// Below this a frame counts as unsung when deciding what may be skipped.
/// Stricter than [`VOCAL_ACTIVE_THRESHOLD`]: a missed voice costs a line of
/// the song, a false one only costs a longer intro.
const UNSUNG_THRESHOLD: f64 = 0.45;
/// Upstream bass-swap tuning constants (TransitionPlanner.kt:351-364).
const HANDOFF_FRACTION: f64 = 0.5;
const DEFAULT_BASS_SWAP_FRACTION: f64 = 0.7;
const MAX_BASS_SWAP_FRACTION: f64 = 0.85;
const MIN_BASS_STRUCTURE_SCORE: f64 = 0.25;
const BASS_SWAP_MAX_SECONDS: f64 = 6.0;
/// Album tracks played in order still join, they just do not get a DJ blend.
///
/// Upstream uses 0.12 s here (TransitionPlanner.kt:901), which is a splice.
/// A few seconds of equal-power is the shortest ramp that still reads as one
/// record giving way to the next.
const GAPLESS_FADE_SECONDS: f64 = AUTO_MIN_SECONDS;
/// Upstream `MAX_DISCARDED_MUSIC_SECONDS` — a mix-out anchor may not skip more
/// than this much audible music.
const MAX_DISCARDED_MUSIC_SECONDS: f64 = 12.0;
/// Upstream `AUDIBLE_ENERGY_FRACTION` — the energy threshold that counts a
/// point as audible when measuring skipped music.
const AUDIBLE_ENERGY_FRACTION: f64 = 0.1;
/// Upstream WSOLA phrase-switch constants (TransitionPlanner.kt:329-374),
/// plus the long blend a confident, unclashing pair is allowed.
const MIN_FADE_BEATS: usize = 4;
/// Upstream ceiling. A confident beat match may go further; see
/// [`LONG_BLEND_BEATS`].
const UPSTREAM_MAX_FADE_BEATS: usize = 16;
const UPSTREAM_MAX_OVERLAP_SECONDS: f64 = 16.0;
/// Apple-style long blend: up to 64 beats / 32 s when both grids are trusted
/// and the vocal-clash loop does not shrink it. 64 beats at 120 BPM is 32 s.
const LONG_BLEND_BEATS: usize = 64;
const LONG_BLEND_SECONDS: f64 = 32.0;
/// After the blend, walk the matched tempo back to the record's own over
/// this many beats of the tempo it was matched to: slow enough that the walk
/// is not heard as the song picking up. Every beat of it runs through the
/// stretcher, so it is no longer than that.
const POST_BLEND_GLIDE_BEATS: f64 = 16.0;
/// A stretch this close to unity drifts less than 10 ms across the longest
/// blend, which is inside what the ear hears as one beat. Matching it would
/// buy nothing and run the whole blend through the stretcher.
const NEGLIGIBLE_STRETCH: f64 = 0.010 / LONG_BLEND_SECONDS;
/// Incoming level while it plays underneath, before the swap.
const BED_GAIN_DB: f64 = -14.0;
const ARRANGEMENT_OVERLAP_BEATS: f64 = 8.0;
const MIN_CLEARANCE_SECONDS: f64 = 5.0;
const VOCAL_CLASH_TOLERANCE: f64 = 0.05;

pub fn plan_pair(
    outgoing_path: &str,
    incoming_path: &str,
    outgoing_text: &str,
    incoming_text: &str,
    album_sequential: bool,
    crossfade_seconds: f64,
    outgoing_duration_hint: f64,
    incoming_duration_hint: f64,
    skip_vocals: bool,
    tier_label: &str,
    allow_effects: bool,
    decode: impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
    duration_of: impl Fn(&str) -> f64,
) -> TransitionPlan {
    plan_pair_with_phrase_bars(
        outgoing_path,
        incoming_path,
        outgoing_text,
        incoming_text,
        album_sequential,
        crossfade_seconds,
        outgoing_duration_hint,
        incoming_duration_hint,
        skip_vocals,
        tier_label,
        allow_effects,
        0,
        true,
        || 0.0,
        decode,
        duration_of,
    )
}

pub fn plan_pair_with_phrase_bars(
    outgoing_path: &str,
    incoming_path: &str,
    outgoing_text: &str,
    incoming_text: &str,
    album_sequential: bool,
    crossfade_seconds: f64,
    outgoing_duration_hint: f64,
    incoming_duration_hint: f64,
    skip_vocals: bool,
    tier_label: &str,
    allow_effects: bool,
    phrase_bars: u32,
    loopmix_enabled: bool,
    heard_until: impl Fn() -> f64,
    decode: impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
    duration_of: impl Fn(&str) -> f64,
) -> TransitionPlan {
    let fade = if crossfade_seconds > 0.0 {
        crossfade_seconds.clamp(1.0, 12.0)
    } else {
        AUTO_FALLBACK_SECONDS
    };
    // Upstream `BLOCKED_TEXT`: spoken or already-performed material is never
    // smart-mixed — fall back to a plain equal-power crossfade.
    //
    // Even this one carries the outgoing track's length, because a plain
    // crossfade is still *scheduled* against the end of the outgoing track and
    // the mixer has to know where that is.
    let hinted_duration = |hint: f64, path: &str| {
        if hint.is_finite() && hint > 0.0 {
            hint
        } else {
            duration_of(path)
        }
    };
    let outgoing_duration = hinted_duration(outgoing_duration_hint, outgoing_path);
    let out = analyze_cached(outgoing_path, skip_vocals, &decode, outgoing_duration);
    // Spoken or already-performed material is never smart-mixed. The fallback
    // is still anchored on the outgoing content end, so it does not wait out
    // the trailing silence and then cut.
    if blocked_text(outgoing_text) || blocked_text(incoming_text) {
        return one_voice(&out, outgoing_path, incoming_path, plain_fallback(fade, &out), skip_vocals,
                         hinted_duration(incoming_duration_hint, incoming_path), &decode);
    }

    // Upstream gapless path (TransitionPlanner.kt:893-905): an album played
    // through in order skips the DJ blend, unless the outgoing track has an
    // interior energy cliff worth mixing out of. The join itself is still a
    // ramp — upstream's 0.12 s handoff is a cut.
    if album_sequential {
        let (anchor, _) = resolve_mix_out_anchor(&out);
        let end = if out.content_end > 0.0 {
            out.content_end
        } else {
            out.duration
        };
        let has_interior_mix_out = anchor > 0.0 && anchor < end - 1.0;
        if !has_interior_mix_out {
            let plan = TransitionPlan {
                style: TransitionStyle::Gapless,
                bass_swap: false,
                bass_swap_fraction: DEFAULT_BASS_SWAP_FRACTION,
                filter_sweep: 0.0,
                vocal_overlap: 0.0,
                fade_seconds: GAPLESS_FADE_SECONDS,
                outgoing_hold_seconds: 0.0,
                incoming_up_seconds: 0.0,
                under_voice_db: 0.0,
                one_after_the_other: false,
                bridge_start_seconds: 0.0,
                bridge_seconds: 0.0,
                bridge_repeats: 0,
                loopmix_out_loop_start: 0.0,
                loopmix_out_loop_end: 0.0,
                loopmix_in_loop_start: 0.0,
                loopmix_in_loop_end: 0.0,
                loopmix_fold: 1.0,
                loopmix_enter_bars: 0,
                loopmix_ramp_bars: 0,
                loopmix_exit_bars: 0,
                loopmix_total_bars: 0,
                loopmix_out_bars: 0,
                loopmix_in_bars: 0,
                effect_seconds: 0.0,
                effect_start_seconds: 0.0,
                transition_end_seconds: 0.0,
                cue_seconds: 0.0,
                playback_rate: 1.0,
                bed_fraction: 0.0,
                bed_gain_db: 0.0,
                dip_depth: 0.0,
                dip_width: 0.0,
                post_glide_seconds: 0.0,
                outgoing_duration_seconds: outgoing_duration,
                ride_db: 0.0,
                beat_seconds: 0.0,
                reason: String::new(),
            };
            return one_voice(&out, outgoing_path, incoming_path, plan, skip_vocals,
                             hinted_duration(incoming_duration_hint, incoming_path), &decode);
        }
    }

    let incoming_duration = hinted_duration(incoming_duration_hint, incoming_path);
    let inc = analyze_cached(incoming_path, skip_vocals, &decode, incoming_duration);

    // The most ambitious move: a beat-matched, harmonically-compatible pair gets
    // a WSOLA phrase-switch before the adaptive overlap (upstream `phraseSwitch`).
    let finished = |out: &Analysis, inc: &Analysis, mut plan: TransitionPlan| {
        respect_music_edges(out, inc, &mut plan);
        bound_cue(inc, &mut plan);
        plan
    };
    // An effect that would leave a hole gives way to a blend that does not.
    let shaped = |out: &Analysis, inc: &Analysis| {
        let plan = plan_from_with_phrase_bars(out, inc, fade, allow_effects, phrase_bars, loopmix_enabled);
        if plan.effect_seconds <= 0.0 {
            return plan;
        }
        let blend = plan_from_with_phrase_bars(out, inc, fade, false, phrase_bars, loopmix_enabled);
        match (seam::hollow(out, inc, &plan), seam::hollow(out, inc, &blend)) {
            (Some(effect), Some(plain)) if effect > 0.25 && effect > plain + 0.1 => blend,
            _ => plan,
        }
    };
    let ordinary = |out: &Analysis, inc: &Analysis| {
        finished(out, inc, phrase_switch(out, inc).unwrap_or_else(|| shaped(out, inc)))
    };
    let (mut out, mut inc) = (with_lyric(outgoing_path, out), with_lyric(incoming_path, inc));
    let mut plan = ordinary(&out, &inc);
    // An album's songs follow each other as they were put together.
    if !album_sequential && wishes().free_joins && !comparing() {
        let mut found = seam::compare(&out, &inc, &plan, heard_until(), !skip_vocals);
        // Voices decide most of it, and most of a record was only guessed at:
        // they are listened for where it matters, and the pair compared again.
        for _ in 0..if skip_vocals { 0 } else { MAX_VOICE_CHECKS } {
            let Some(compared) = found else { break };
            let (leaving, entering) = compared.unheard(&out, &inc);
            if leaving.is_empty() && entering.is_empty() { break }
            let known = out.voice_windows.len() + inc.voice_windows.len();
            for window in leaving { out = listen_for_voices(&out, outgoing_path, window, &decode) }
            for window in entering { inc = listen_for_voices(&inc, incoming_path, window, &decode) }
            if out.voice_windows.len() + inc.voice_windows.len() == known { break }
            plan = ordinary(&out, &inc);
            found = seam::compare(&out, &inc, &plan, heard_until(), !skip_vocals);
        }
        // Listened to as far as it goes: what is still a guess is no join.
        if !skip_vocals { found = seam::compare(&out, &inc, &plan, heard_until(), false) }
        let better = found.and_then(|compared| {
            let (leaving, entering) = compared.unheard(&out, &inc);
            compared.better(leaving.is_empty() && entering.is_empty())
        });
        if let Some(seam) = better {
            let (mut leaving, mut entered) = (Analysis::clone(&out), Analysis::clone(&inc));
            leaving.leave_over = Some((seam.start, seam.end));
            entered.enter_at = Some(seam.entry);
            plan = finished(&leaving, &entered, shaped(&leaving, &entered));
            plan.reason = format!(
                "joined where they fit best, {:.0}s before the end and {:.0}s in; {}",
                (edges::content_end_of(&out) - plan.transition_end_seconds).max(0.0), plan.cue_seconds, plan.reason
            );
        }
    }
    // However the pair is joined, the outgoing finishes what it has to say.
    if !album_sequential && plan.transition_end_seconds > 0.0 {
        if let Some(over) = seam::last_word_after(&out, plan.transition_end_seconds) {
            // The words stay clear of most of the blend, where there is room.
            let end = (over + 0.5 * plan.fade_seconds).min(edges::content_end_of(&out));
            let mut leaving = Analysis::clone(&out);
            leaving.leave_over = Some(((end - plan.fade_seconds).max(0.0), end));
            plan = finished(&leaving, &inc, shaped(&leaving, &inc));
        }
    }
    // And no voice comes in before the other is done, whatever was planned
    // above. Every new join brings stretches nobody has listened to yet.
    if !comparing() {
        let mut known = true;
        for _ in 0..MAX_VOICE_CHECKS {
            (out, inc) = listened_to(out, outgoing_path, inc, incoming_path, &plan, &decode);
            known = !voices::unknown(&out, &inc, &plan);
            if !known || seam::allowed(&out, &inc, &plan) { break }
            plan = kept_apart(&out, &inc, &plan, heard_until(), &finished);
        }
        if known {
            voices::lead(&out, &inc, &mut plan, heard_until());
        } else {
            let entry = incoming_top(&inc);
            voices::careful(&mut plan, edges::content_end_of(&out));
            plan.cue_seconds = entry;
        }
    }
    // Somebody sings to the end of the one and from the start of the other, and
    // hardly a moment is left between the two: heard as a cut, with no mix at
    // all. The one fades instead, and then the other comes.
    if !album_sequential && !comparing() && plan.effect_seconds <= 0.0
        && plan.fade_seconds > 0.0 && (plan.fade_seconds < SHORTEST_MIX_SECONDS || voices::hurried(&out, &inc, &plan))
    {
        voices::careful(&mut plan, edges::content_end_of(&out));
        plan.fade_seconds = voices::CAREFUL_SECONDS.min(edges::content_end_of(&out) / 3.0);
        plan.cue_seconds = incoming_top(&inc);
        plan.reason = "one song after the other: both are sung right where they meet".into();
    }
    // An album is mastered to run on as it is.
    if !album_sequential { plan.ride_db = edges::level_ride(&out, &inc, &plan) }
    record_transition_edges(&out, &inc, &plan);
    log_plan(&out, &inc, &plan, tier_label);
    plan
}

/// Where a record begins to be heard.
fn incoming_top(analysis: &Analysis) -> f64 {
    analysis.audible_start_time.max(0.0).min(seam::latest_entry(analysis))
}

/// Both records listened to for voices all through the plan's blend.
fn listened_to(
    mut out: std::sync::Arc<Analysis>, outgoing_path: &str, mut inc: std::sync::Arc<Analysis>, incoming_path: &str,
    plan: &TransitionPlan, decode: &impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
) -> (std::sync::Arc<Analysis>, std::sync::Arc<Analysis>) {
    let (start, end) = seam::blend_of(&out, plan);
    let long = (end - start) * plan.playback_rate.max(0.5);
    out = listen_all_through(out, outgoing_path, (start, end), decode);
    inc = listen_all_through(inc, incoming_path, (plan.cue_seconds, plan.cue_seconds + long), decode);
    (out, inc)
}

/// The analysis with the ear's answer for all of `window` in it.
fn listen_all_through(
    mut analysis: std::sync::Arc<Analysis>, path: &str, window: (f64, f64),
    decode: &impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
) -> std::sync::Arc<Analysis> {
    for _ in 0..3 {
        let Some(gap) = analysis.unlistened(window.0, window.1) else { break };
        let known = analysis.voice_windows.len();
        analysis = listen_for_voices(&analysis, path, gap, decode);
        if analysis.voice_windows.len() == known { break }
    }
    analysis
}

/// A join that is no mix, an album's or a podcast's, kept as short as the two
/// voices ask for.
fn one_voice(
    out: &std::sync::Arc<Analysis>, outgoing_path: &str, incoming_path: &str, mut plan: TransitionPlan, skip_vocals: bool,
    incoming_duration: f64, decode: &impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
) -> TransitionPlan {
    if comparing() { return plan }
    let inc = analyze_cached(incoming_path, skip_vocals, decode, incoming_duration);
    let (out, inc) = (with_lyric(outgoing_path, out.clone()), with_lyric(incoming_path, inc));
    let (out, inc) = listened_to(out, outgoing_path, inc, incoming_path, &plan, decode);
    if voices::unknown(&out, &inc, &plan) {
        voices::careful(&mut plan, edges::content_end_of(&out));
        return plan;
    }
    while plan.fade_seconds > voices::SHORTEST_CROSSING_SECONDS && voices::crossed(&out, &inc, &plan) > voices::MAX_CROSSED_SECONDS {
        plan.fade_seconds = (plan.fade_seconds - 0.25).max(voices::SHORTEST_CROSSING_SECONDS);
    }
    voices::lead(&out, &inc, &mut plan, 0.0);
    plan
}

/// The plan for a pair whose own put two voices together or left out too much:
/// the same pair, joined where neither happens.
fn kept_apart(
    out: &Analysis, inc: &Analysis, plan: &TransitionPlan, not_before: f64,
    finished: &impl Fn(&Analysis, &Analysis, TransitionPlan) -> TransitionPlan,
) -> TransitionPlan {
    let seam = seam::apart(out, inc, plan, not_before);
    // Shorter than this there is nothing for a filter or a bass to do.
    if seam.fade() >= 3.0 {
        let (mut leaving, mut entered) = (Analysis::clone(out), Analysis::clone(inc));
        leaving.leave_over = Some((seam.start, seam.end));
        entered.enter_at = Some(seam.entry);
        let mut made = finished(&leaving, &entered, plan_from_with_phrase_bars(&leaving, &entered, seam.fade(), false, 0, false));
        if (made.transition_end_seconds - seam.end).abs() < 0.5 && seam::allowed(out, inc, &made) {
            made.reason = format!("one voice at a time; {}", made.reason);
            return made;
        }
    }
    let mut simple = plain_fallback(seam.fade(), out);
    simple.transition_end_seconds = seam.end;
    simple.cue_seconds = seam.entry;
    simple.reason = "one voice at a time: a plain crossing".into();
    simple
}

/// Shorter than this a crossing is heard as a cut.
const SHORTEST_MIX_SECONDS: f64 = 2.4;

/// What the listener lets a mix do.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Wishes {
    /// Leave and enter the songs wherever they fit best, instead of at the end
    /// of one and the beginning of the other.
    pub free_joins: bool,
    /// Play the incoming a little faster to meet the outgoing's beat.
    pub may_speed_up: bool,
}

static FREE_JOINS: AtomicBool = AtomicBool::new(true);
static MAY_SPEED_UP: AtomicBool = AtomicBool::new(false);

pub(crate) fn wishes() -> Wishes {
    Wishes { free_joins: FREE_JOINS.load(Ordering::Relaxed), may_speed_up: MAY_SPEED_UP.load(Ordering::Relaxed) }
}

/// Counts from the next plan on.
pub(crate) fn set_wishes(wishes: Wishes) {
    FREE_JOINS.store(wishes.free_joins, Ordering::Relaxed);
    MAY_SPEED_UP.store(wishes.may_speed_up, Ordering::Relaxed);
}

thread_local! {
    static COMPARING: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

/// While it lives, plans made on this thread are for comparing pairs, not for
/// playing one: where exactly two songs would be joined is not looked for, which
/// takes the vocal model several listens for every pair.
pub(crate) struct Comparing(());

impl Comparing {
    pub(crate) fn start() -> Self {
        COMPARING.with(|c| c.set(true));
        Self(())
    }
}

impl Drop for Comparing {
    fn drop(&mut self) {
        COMPARING.with(|c| c.set(false));
    }
}

fn comparing() -> bool {
    COMPARING.with(std::cell::Cell::get)
}

/// Whether a song has been studied already.
pub(crate) fn studied(path: &str, skip_vocals: bool) -> bool {
    cache::analysis_cache::has(path, skip_vocals)
}

/// How many times the voices around a pair's joins are listened to.
const MAX_VOICE_CHECKS: usize = 4;

/// The analysis with the vocal model's answer for `window` in it, kept for the
/// next plan of the same record.
fn listen_for_voices(
    analysis: &std::sync::Arc<Analysis>,
    path: &str,
    window: (f64, f64),
    decode: &impl Fn(&str, f64, f64, bool) -> Option<(Vec<f32>, u32, f64)>,
) -> std::sync::Arc<Analysis> {
    if analysis.unlistened(window.0, window.1).is_none() {
        return analysis.clone();
    }
    let length = vocal::MAX_WINDOW_SECONDS;
    let middle = (window.0 + window.1) / 2.0;
    let latest = (edges::content_end_of(analysis) - length).max(0.0);
    let mut heard = Analysis::clone(analysis);
    let from = (middle - length / 2.0).clamp(0.0, latest);
    analysis::ingest_vocals(&mut heard, path, from, length, decode);
    if heard.voice_windows.len() == analysis.voice_windows.len() {
        // No model, or nothing to read: not asked again for this plan.
        return analysis.clone();
    }
    cache::analysis_cache::update(path, &heard);
    std::sync::Arc::new(heard)
}

/// One line per planned transition, with the evidence that produced it.
///
/// The bug this exists to make diagnosable was invisible from the outside: a
/// track that lost forty-five seconds to a mix-in sounded exactly like a track
/// that had always been cued that way, and the mixer's `voice opened: …` line
/// reports the symptom (a large `start`) without the cause. These are the
/// inputs to [`incoming_cue`] and to [`assess`], so a wrong cue can be traced to
/// the read that produced it.
fn log_plan(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan, tier: &str) {
    let grid = |a: &Analysis| {
        format!(
            "bpm={:.1} conf={:.2} beat={:.3} downbeats={} audible={:.1} content_end={:.1} dur={:.1} vocal_p={:.2} \
             key={}@{:.2}",
            a.bpm,
            a.beat_confidence,
            a.beat_interval,
            a.downbeats.len(),
            a.audible_start_time,
            a.content_end,
            a.duration,
            a.vocal_probability,
            if a.key.is_empty() { "?" } else { a.key.as_str() },
            a.key_confidence,
        )
    };
    // What the plan could see about the voice, beside the whole-track scalar
    // the effect rule used to read. `vocal_p` is one number for the record; the
    // tail and the head are the two windows an actual handover covers.
    let window_vocal = |a: &Analysis, from: f64, to: f64| {
        vocal_activity_between(a, from, to)
            .map(|value| format!("{value:.2}"))
            .unwrap_or_else(|| "-".into())
    };
    let out_beat = if outgoing.beat_interval > 0.0 {
        outgoing.beat_interval
    } else {
        0.5
    };
    let in_beat = if incoming.beat_interval > 0.0 {
        incoming.beat_interval
    } else {
        0.5
    };
    let out_end = if outgoing.content_end > 0.0 {
        outgoing.content_end
    } else {
        outgoing.duration
    };
    let in_start = incoming.audible_start_time.max(0.0);
    log::info!(
        "automix plan [{}] style={:?} cue={:.2}s fade={:.2}s end={:.1}s rate={:.4} \
         bed={:.2}@{:.0}dB dip={:.2} glide={:.1}s vocal_overlap={:.2} bass_swap={}@{:.2}",
        tier,
        plan.style,
        plan.cue_seconds,
        plan.fade_seconds,
        plan.transition_end_seconds,
        plan.playback_rate,
        plan.bed_fraction,
        plan.bed_gain_db,
        plan.dip_depth,
        plan.post_glide_seconds,
        plan.vocal_overlap,
        plan.bass_swap,
        plan.bass_swap_fraction,
    );
    log::info!(
        "automix out [{}]: {} vocal_tail={}",
        if outgoing.analysis_source.is_empty() {
            "dsp"
        } else {
            &outgoing.analysis_source
        },
        grid(outgoing),
        window_vocal(outgoing, out_end - 8.0 * out_beat, out_end)
    );
    log::info!(
        "automix in [{}]: {} vocal_head={}",
        if incoming.analysis_source.is_empty() {
            "dsp"
        } else {
            &incoming.analysis_source
        },
        grid(incoming),
        window_vocal(incoming, in_start, in_start + 8.0 * in_beat)
    );
    last_sources::set(&outgoing.analysis_source, &incoming.analysis_source);
}

/// The plain equal-power fallback shared by the speech guard and the tier.
///
/// Anchored on the outgoing mix-out (or its content end), never on the file's
/// last byte — that is the silence after the song, and fading there is why a
/// transition waited for one record to finish before the next began.
fn plain_fallback(fade: f64, outgoing: &Analysis) -> TransitionPlan {
    let mut end = resolve_mix_out_anchor(outgoing).0;
    if end <= 0.0 {
        end = if outgoing.content_end > 0.0 {
            outgoing.content_end
        } else {
            outgoing.duration
        };
    }
    TransitionPlan {
        style: TransitionStyle::EqualPower,
        bass_swap: false,
        bass_swap_fraction: DEFAULT_BASS_SWAP_FRACTION,
        filter_sweep: 0.0,
        vocal_overlap: 0.0,
        fade_seconds: fade,
        outgoing_hold_seconds: 0.0,
        incoming_up_seconds: 0.0,
        under_voice_db: 0.0,
        one_after_the_other: false,
        bridge_start_seconds: 0.0,
        bridge_seconds: 0.0,
        bridge_repeats: 0,
        loopmix_out_loop_start: 0.0,
        loopmix_out_loop_end: 0.0,
        loopmix_in_loop_start: 0.0,
        loopmix_in_loop_end: 0.0,
        loopmix_fold: 1.0,
        loopmix_enter_bars: 0,
        loopmix_ramp_bars: 0,
        loopmix_exit_bars: 0,
        loopmix_total_bars: 0,
        loopmix_out_bars: 0,
        loopmix_in_bars: 0,
        effect_seconds: 0.0,
        effect_start_seconds: 0.0,
        transition_end_seconds: end,
        cue_seconds: 0.0,
        playback_rate: 1.0,
        bed_fraction: 0.0,
        bed_gain_db: 0.0,
        dip_depth: 0.0,
        dip_width: 0.0,
        post_glide_seconds: 0.0,
        outgoing_duration_seconds: outgoing.duration,
        ride_db: 0.0,
        beat_seconds: 0.0,
        reason: String::new(),
    }
}

/// Upstream `BLOCKED_TEXT` regex, `\b(podcast|episode|audiobook)\b`
/// case-insensitive, checked with word boundaries, no regex dependency.
/// Upstream blocks live, concert and performance too. That took the mix from
/// every song with one of these words in its name, or its album's.
fn blocked_text(text: &str) -> bool {
    const BLOCKED: [&str; 3] = ["podcast", "episode", "audiobook"];
    let lower = text.to_lowercase();
    let bytes = lower.as_bytes();
    for word in BLOCKED {
        let mut start = 0;
        while let Some(relative) = lower[start..].find(word) {
            let absolute = start + relative;
            let before_ok = absolute == 0 || !bytes[absolute - 1].is_ascii_alphanumeric();
            let end = absolute + word.len();
            let after_ok = end == bytes.len() || !bytes[end].is_ascii_alphanumeric();
            if before_ok && after_ok {
                return true;
            }
            start = absolute + word.len();
        }
    }
    false
}
