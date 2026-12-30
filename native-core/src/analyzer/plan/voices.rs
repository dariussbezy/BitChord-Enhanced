//! One voice at a time.
//!
//! While two records play, the incoming's voice comes in after the outgoing's
//! last word, and never between two of them: voices that take turns are as much
//! two people singing at once as voices that meet. What nobody has listened to
//! counts as sung. The outgoing's last words are heard as loud as the rest of
//! the song, with the music of the next one under them, and the next one is up
//! by the time its own voice arrives.

use super::analysis::Analysis;
use super::choose::energy_between;
use super::cue::beat_seconds_of;
use super::edges::content_end_of;
use super::key::{key_distance, trusted_key};
use super::seam::{blend_of, earliest_leave};
use super::technique::loud_reference;
use crate::mixer::{TransitionPlan, TransitionStyle};

/// From here on the ear for voices is believed. Low, because a missed voice is
/// two people singing at once and a false one a shorter blend: on 39 songs with
/// their sung notes written down it hears 97% of the singing like this.
const HEARD: f64 = 0.32;
/// The same for a moment with nothing sung on either side of it.
const HEARD_ALONE: f64 = 0.5;
/// Quieter than this nobody can be heard singing, listened to or not.
const INAUDIBLE: f64 = 0.05;
/// How far two voices may miss each other: the grain of the curves.
pub(super) const MAX_CROSSED_SECONDS: f64 = 0.3;
/// How far below the singing the other song's music is kept while the two are
/// heard together, as loud as each of them is just there. A loud beat under a
/// quiet last line comes down further than a soft intro under a chorus.
const UNDER_WORDS_DB: f64 = -10.0;
const SOFTEST_UNDER_DB: f64 = -18.0;
const LOUDEST_UNDER_DB: f64 = -6.0;
/// The shortest crossing left after the last word.
pub(super) const SHORTEST_CROSSING_SECONDS: f64 = 0.5;

/// When somebody sings in a record.
pub(super) struct Voices {
    times: Vec<f64>,
    /// The last moment up to each point that is sung, and the first from it on.
    last: Vec<f64>,
    next: Vec<f64>,
    /// Nothing at all is known: sung from end to end.
    unknown: bool,
    grain: f64,
}

impl Voices {
    /// `sure` counts what nobody has listened to as sung. Without it such
    /// moments are taken for music, which is for looking around only.
    pub(super) fn of(analysis: &Analysis, sure: bool) -> Self {
        let (curve, mask) = (&analysis.energy_curve, &analysis.vocal_activity_mask);
        if curve.len() < 2 || curve.len() != mask.len() {
            return Self { times: Vec::new(), last: Vec::new(), next: Vec::new(), unknown: sure, grain: 0.0 };
        }
        let level = |i: usize| -> f64 {
            if curve[i].energy < INAUDIBLE { return 0.0 }
            if analysis.hears_voices_at(curve[i].time) { return mask[i] }
            if sure { 1.0 } else { 0.0 }
        };
        let sung: Vec<bool> = (0..curve.len()).map(|i| {
            let here = level(i);
            here >= HEARD_ALONE || here >= HEARD
                && (i > 0 && level(i - 1) >= HEARD || i + 1 < curve.len() && level(i + 1) >= HEARD)
        }).collect();
        let times: Vec<f64> = curve.iter().map(|p| p.time).collect();
        let grain = ((times[times.len() - 1] - times[0]) / (times.len() - 1) as f64).clamp(0.0, 0.5);
        let mut last = vec![f64::NEG_INFINITY; times.len()];
        let mut next = vec![f64::INFINITY; times.len()];
        let mut seen = f64::NEG_INFINITY;
        for i in 0..times.len() {
            if sung[i] { seen = times[i] + grain / 2.0 }
            last[i] = seen;
        }
        seen = f64::INFINITY;
        for i in (0..times.len()).rev() {
            if sung[i] { seen = (times[i] - grain / 2.0).max(0.0) }
            next[i] = seen;
        }
        Self { times, last, next, unknown: false, grain }
    }

    /// The end of the last singing in a stretch.
    pub(super) fn last_in(&self, from: f64, until: f64) -> Option<f64> {
        if self.unknown { return (until > from).then_some(until) }
        let at = self.times.partition_point(|t| *t - self.grain / 2.0 < until).checked_sub(1)?;
        let last = self.last[at].min(until);
        (last > from).then_some(last)
    }

    /// The beginning of the first singing from `from` on.
    pub(super) fn first_from(&self, from: f64) -> Option<f64> {
        if self.unknown { return Some(from) }
        let at = self.times.partition_point(|t| *t + self.grain / 2.0 <= from);
        self.next.get(at).filter(|t| t.is_finite()).map(|t| t.max(from))
    }

    fn sung_at(&self, t: f64) -> bool {
        self.last_in(t - 0.02, t + 0.02).is_some()
    }
}

/// Where the outgoing record is `t` seconds into the blend: a part of it may
/// be played again on the way.
fn outgoing_at(plan: &TransitionPlan, start: f64, t: f64) -> f64 {
    if plan.is_loopmix() {
        let long = plan.loopmix_out_loop_end - plan.loopmix_out_loop_start;
        return plan.loopmix_out_loop_start + if long > 0.0 { t % long } else { 0.0 };
    }
    let again = plan.bridge_seconds * f64::from(plan.bridge_repeats);
    if again <= 0.0 { return start + t }
    let since = start + t - plan.bridge_start_seconds;
    if since < plan.bridge_seconds { return start + t }
    if since < plan.bridge_seconds + again { return plan.bridge_start_seconds + since % plan.bridge_seconds }
    start + t - again
}

/// The end of the outgoing's last word and the beginning of the incoming's
/// first, in seconds from the start of the blend.
fn words(out: &Voices, inc: &Voices, outgoing: &Analysis, plan: &TransitionPlan) -> (Option<f64>, Option<f64>) {
    const STEP: f64 = 0.05;
    let (start, end) = blend_of(outgoing, plan);
    let fade = end - start;
    let plain = !plan.is_loopmix() && plan.bridge_repeats == 0;
    let mut last = if plain {
        out.last_in(start, end).map(|t| t - start)
    } else {
        (0..(fade / STEP) as usize).rev().map(|i| i as f64 * STEP).find(|t| out.sung_at(outgoing_at(plan, start, *t)))
    };
    // A technique repeats and draws out what it is given.
    if plan.effect_seconds > 0.0 && last.is_some_and(|t| t > plan.effect_start_seconds - start + 0.1) {
        last = Some(fade + 2.0 * plan.beat_seconds.clamp(0.0, 1.5));
    }
    let rate = if plan.playback_rate.is_finite() && plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 };
    let first = inc.first_from(plan.cue_seconds).map(|t| (t - plan.cue_seconds) / rate);
    (last, first.filter(|t| *t < fade.max(last.unwrap_or(0.0))))
}

/// By how much the incoming's voice comes in before the outgoing's is done.
pub(super) fn crossed(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> f64 {
    match words(&Voices::of(outgoing, true), &Voices::of(incoming, true), outgoing, plan) {
        (Some(last), Some(first)) => (last - first).max(0.0),
        _ => 0.0,
    }
}

/// Whether an effect has the incoming's first words under it: it is up only
/// once the effect has let go of the outgoing.
pub(super) fn buried(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> bool {
    if plan.effect_seconds <= 0.0 || plan.is_loopmix() { return false }
    let (_, first) = words(&Voices::of(outgoing, true), &Voices::of(incoming, true), outgoing, plan);
    first.is_some_and(|first| first < plan.fade_seconds - 0.4 * plan.effect_seconds)
}

/// What takes the music of `other` to where it leaves the words of `singing`
/// clear. Each is measured against its own loud passages: the songs as wholes
/// are made as loud as each other elsewhere.
fn under(singing: &Analysis, words: (f64, f64), other: &Analysis, music: (f64, f64)) -> f64 {
    let level = |song: &Analysis, (from, until): (f64, f64)| {
        let loud = loud_reference(song).filter(|v| *v > 0.0)?;
        energy_between(song, from, until.max(from + 1.0)).filter(|v| *v > 0.0).map(|v| 20.0 * (v / loud).log10())
    };
    let louder = match (level(other, music), level(singing, words)) {
        (Some(music), Some(words)) => music - words,
        _ => 0.0,
    };
    (UNDER_WORDS_DB - louder).clamp(SOFTEST_UNDER_DB, LOUDEST_UNDER_DB)
}

/// Whether nothing at all is known of who sings in one of the two during the
/// blend: no ear for voices, no lyric, or a file that is not all there.
pub(super) fn unknown(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> bool {
    let deaf = |song: &Analysis, from: f64, until: f64| {
        song.energy_curve.is_empty() || !song.voice_from_lyric && song.unlistened(from, until).is_some()
    };
    let (start, end) = blend_of(outgoing, plan);
    deaf(outgoing, start, end) || deaf(incoming, plan.cue_seconds, plan.cue_seconds + plan.fade_seconds)
}

/// How long a crossing is when nobody knows who sings where.
pub(super) const CAREFUL_SECONDS: f64 = 6.5;

/// Makes `plan` one that is right whoever sings: the one song goes, and then
/// the other comes.
pub(super) fn careful(plan: &mut TransitionPlan, end: f64) {
    plan.style = TransitionStyle::EqualPower;
    plan.one_after_the_other = true;
    plan.fade_seconds = CAREFUL_SECONDS;
    plan.transition_end_seconds = end;
    plan.bass_swap = false;
    plan.filter_sweep = 0.0;
    plan.vocal_overlap = 0.0;
    plan.playback_rate = 1.0;
    plan.post_glide_seconds = 0.0;
    plan.outgoing_hold_seconds = 0.0;
    plan.bed_fraction = 0.0;
    plan.dip_depth = 0.0;
    plan.effect_seconds = 0.0;
    plan.bridge_repeats = 0;
    plan.bridge_seconds = 0.0;
    plan.loopmix_total_bars = 0;
    plan.reason = "one song after the other: who sings where is not known".into();
}

/// How much of the crossing there should be between the last word of the one
/// and the first of the other.
const CROSSING_SECONDS: f64 = 3.5;
/// How much of the outgoing's music still plays as the incoming's voice comes
/// in after a breath: less, and the one is gone before the other is there.
const LEFT_FOR_VOICE_SECONDS: f64 = 1.0;
/// How long the incoming takes at least to come up once the outgoing has let
/// go. Faster is heard as a cut, however well the bars fit.
const SOFTEST_SECONDS: f64 = 2.5;
/// And where it sings from its first moment on: a word that comes up is softer
/// than one that is there at once.
const SOFTEST_RISE_SECONDS: f64 = 1.8;
/// An effect with less time than this is a click and not an effect.
const SHORTEST_EFFECT_SECONDS: f64 = 1.5;
/// For how long the outgoing's music goes on under the incoming's voice, when
/// their beats are together, and when they are not.
const UNDER_VOICE_SECONDS: f64 = 8.0;
const UNDER_VOICE_APART_SECONDS: f64 = 3.5;
/// How long a blend is made where the incoming has the music for it.
const LONG_BARS: f64 = 8.0;
const LONG_SECONDS: f64 = 16.0;
const LONG_APART_SECONDS: f64 = 8.0;

/// Shapes a blend around the words in it: the outgoing's are not faded, the
/// incoming is up for its own, and there is as much music for the two of them
/// as the pair has.
pub(super) fn lead(outgoing: &Analysis, incoming: &Analysis, plan: &mut TransitionPlan, not_before: f64) {
    if plan.is_loopmix() || plan.fade_seconds <= 0.0 { return }
    let (out, inc) = (Voices::of(outgoing, true), Voices::of(incoming, true));
    let rate = if plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 };
    if plan.effect_seconds > 0.0 && plan.effect_seconds < SHORTEST_EFFECT_SECONDS && plan.style != TransitionStyle::DropCut {
        plan.style = TransitionStyle::EqualPower;
        plan.effect_seconds = 0.0;
        plan.effect_start_seconds = 0.0;
        plan.filter_sweep = 0.0;
        plan.bass_swap = false;
    }
    if plan.effect_seconds > 0.0 || plan.style.is_effect() {
        // Before an effect the next song is only let in under the last words.
        if let (Some(said), _) = words(&out, &inc, outgoing, plan) {
            let (start, _) = blend_of(outgoing, plan);
            let said = said.min(plan.fade_seconds);
            let below = under(outgoing, (start, start + said), incoming, (plan.cue_seconds, plan.cue_seconds + said * rate));
            if said > 1.0 && plan.bed_gain_db > below { plan.bed_gain_db = below }
        }
        return;
    }
    let apart = |plan: &TransitionPlan| match words(&out, &inc, outgoing, plan) {
        (Some(last), Some(first)) => (last - first).max(0.0),
        _ => 0.0,
    };
    let together = plan.style == TransitionStyle::DjBlend;
    let clash = key_distance(&trusted_key(outgoing), &trusted_key(incoming)).is_some_and(|d| d > 4);
    if plan.style != TransitionStyle::Gapless && plan.bridge_repeats == 0 {
        more_music(outgoing, incoming, plan, not_before, together, clash, &|plan| words(&out, &inc, outgoing, plan), &apart);
        breath(&out, &inc, outgoing, plan, not_before, together, clash);
    }
    let (last, first) = words(&out, &inc, outgoing, plan);
    let (start, _) = blend_of(outgoing, plan);
    let said = last.unwrap_or(0.0);
    let own = plan.fade_seconds;
    let swap_at = plan.bass_swap_fraction * own;
    // Where the incoming's voice is, less the grain of what is known of it.
    let up = first.map(|t| (t - 0.1).max(said + 0.3)).filter(|t| *t < 0.95 * own)
        .map(|t| t.max((said + SOFTEST_RISE_SECONDS).min(0.7 * own)));
    if let (Some(up), 0) = (up, plan.bridge_repeats) {
        let under = if together && !clash { UNDER_VOICE_SECONDS } else { UNDER_VOICE_APART_SECONDS };
        let least = (earliest_leave(outgoing) - start).max(said + SHORTEST_CROSSING_SECONDS);
        let wanted = (up + under).max(least);
        if wanted < own - 0.25 {
            plan.fade_seconds = wanted;
            plan.transition_end_seconds = start + wanted;
            plan.outgoing_hold_seconds = plan.outgoing_hold_seconds.min(wanted - SHORTEST_CROSSING_SECONDS);
        }
    }
    if plan.style != TransitionStyle::Gapless { settle(outgoing, plan, said) }
    let fade = plan.fade_seconds;
    let hold = said.min(fade - SHORTEST_CROSSING_SECONDS).max(0.0);
    let hold = if hold < 0.4 { 0.0 } else { hold };
    if hold <= plan.outgoing_hold_seconds && up.is_none() { return }
    plan.outgoing_hold_seconds = plan.outgoing_hold_seconds.max(hold);
    plan.incoming_up_seconds = up.filter(|up| *up > plan.outgoing_hold_seconds && *up < 0.95 * fade).unwrap_or(0.0);
    if plan.style == TransitionStyle::Gapless { return }
    // The bass goes over between the two voices.
    let until = if plan.incoming_up_seconds > 0.0 { plan.incoming_up_seconds } else { fade };
    let swap = swap_at.clamp(hold, until.max(hold)) / fade;
    plan.bass_swap_fraction = swap.clamp(0.05, 0.95);
    plan.bed_fraction = 0.0;
    plan.bed_gain_db = under(outgoing, (start, start + hold), incoming, (plan.cue_seconds, plan.cue_seconds + hold * rate));
    if plan.incoming_up_seconds > 0.0 {
        let voice = plan.cue_seconds + plan.incoming_up_seconds * rate;
        let from = start + plan.incoming_up_seconds;
        plan.under_voice_db = under(incoming, (voice, voice + 4.0), outgoing, (from, from + 3.0));
    }
    plan.dip_depth = 0.0;
    // Nothing is kept apart by a filter any more: only one of them sings.
    plan.vocal_overlap = 0.0;
}

/// Leaves the outgoing's last word a moment before the next voice, out of the
/// music it still has: the incoming comes in that much later. Without it one
/// voice follows the other on its heels, and that is heard as a cut. With more
/// of a moment than it takes, both begin earlier instead, and play together for
/// longer.
fn breath(out: &Voices, inc: &Voices, outgoing: &Analysis, plan: &mut TransitionPlan, not_before: f64, together: bool, clash: bool) {
    let rate = if plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 };
    let (start, end) = blend_of(outgoing, plan);
    let Some(first) = inc.first_from(plan.cue_seconds) else { return };
    let last = out.last_in(0.0, end).unwrap_or(0.0);
    let voice = start + (first - plan.cue_seconds) / rate;
    let over = content_end_of(outgoing);
    let beat = beat_seconds_of(outgoing).max(0.05);
    // Beats that are together stay so.
    let whole = |by: f64| { let unit = if together { 4.0 * beat } else { beat }; (by / unit + 0.01).floor() * unit };
    let long = ((voice - start).max(SOFTEST_RISE_SECONDS) + UNDER_VOICE_APART_SECONDS).max(SOFTEST_SECONDS);
    let wanted = (last + CROSSING_SECONDS).min(over - LEFT_FOR_VOICE_SECONDS);
    // Not so late that nothing of the outgoing is left to come in under.
    let later = whole((wanted - voice).min(over - LEFT_FOR_VOICE_SECONDS - start));
    let earlier = whole((voice - wanted).min(long - plan.fade_seconds).min(start - not_before - 2.0));
    let (from, until) = if later >= 0.2 {
        let from = start + later;
        let until = (from + long).min(over.max(outgoing.duration)).max(end.min(over));
        // Left in the middle, nothing is played on into the next line.
        if out.last_in(end, until).is_some() { return }
        (from, until)
    } else if earlier > 0.0 && !clash && last < start {
        (start - earlier, end)
    } else { return };
    let fade = until - from;
    let kept = |at: f64| at + start - from;
    plan.bass_swap_fraction = (kept(plan.bass_swap_fraction * plan.fade_seconds) / fade).clamp(0.05, 0.95);
    if plan.outgoing_hold_seconds > 0.0 {
        plan.outgoing_hold_seconds = kept(plan.outgoing_hold_seconds).clamp(0.0, fade - SHORTEST_CROSSING_SECONDS);
    }
    plan.fade_seconds = fade;
    plan.transition_end_seconds = until;
}

/// Whether the next voice is there as soon as the last word is over, and before
/// its own song has had time to begin: however that is mixed it is a cut.
pub(super) fn hurried(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> bool {
    if plan.is_loopmix() || plan.effect_seconds > 0.0 { return false }
    let (out, inc) = (Voices::of(outgoing, true), Voices::of(incoming, true));
    let (start, end) = blend_of(outgoing, plan);
    let rate = if plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 };
    let (Some(last), Some(first)) = (out.last_in(0.0, end), inc.first_from(plan.cue_seconds)) else { return false };
    let lead = (first - plan.cue_seconds) / rate;
    start + lead - last < 0.8 && lead < 2.5
}

/// Gives the incoming time to come up after a last word, or a last chord, that
/// ends the record: into what is left of the file, where the sound dies away.
fn settle(outgoing: &Analysis, plan: &mut TransitionPlan, said: f64) {
    if plan.bridge_repeats > 0 { return }
    let (start, end) = blend_of(outgoing, plan);
    let held = said.max(plan.outgoing_hold_seconds);
    let short = SOFTEST_SECONDS - (plan.fade_seconds - held);
    // Only where the record itself is over: anywhere else more of it would play.
    if held <= 0.0 || short <= 0.0 || end < content_end_of(outgoing) - 0.3 { return }
    let until = (end + short).min(outgoing.duration).max(end);
    let fade = until - start;
    plan.bass_swap_fraction = (plan.bass_swap_fraction * plan.fade_seconds / fade).clamp(0.05, 0.95);
    plan.fade_seconds = fade;
    plan.transition_end_seconds = until;
}

/// Lets the incoming begin earlier, where it was entered so close to its voice
/// that little is left to mix with. By whole bars, so that beats that are
/// together stay so.
fn more_music(
    outgoing: &Analysis, incoming: &Analysis, plan: &mut TransitionPlan, not_before: f64, together: bool, clash: bool,
    words: &dyn Fn(&TransitionPlan) -> (Option<f64>, Option<f64>), apart: &dyn Fn(&TransitionPlan) -> f64,
) {
    let rate = if plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 };
    let top = incoming.audible_start_time.max(0.0);
    let (bar_in, bar_out) = (4.0 * beat_seconds_of(incoming), 4.0 * beat_seconds_of(outgoing));
    if bar_in <= 0.0 || bar_out <= 0.0 { return }
    let quiet = |plan: &TransitionPlan| energy_between(incoming, plan.cue_seconds, plan.cue_seconds + bar_in).unwrap_or(0.0) < 0.12;
    // First the voice is given room to arrive in.
    if let (last, Some(first)) = words(plan) {
        let short = last.unwrap_or(0.0) + CROSSING_SECONDS.max(0.5 * plan.fade_seconds) - first;
        let bars = (short * rate / bar_in).ceil().min(((plan.cue_seconds - top + 0.05) / bar_in).floor());
        if short > 0.2 && bars >= 1.0 {
            let moved = TransitionPlan { cue_seconds: (plan.cue_seconds - bars * bar_in).max(0.0), ..plan.clone() };
            if apart(&moved) <= MAX_CROSSED_SECONDS && !quiet(&moved) { *plan = moved }
        }
    }
    // Then both begin earlier, as far as the outgoing has got to allows.
    if clash { return }
    let long = if together { (LONG_BARS * bar_out).min(LONG_SECONDS) } else { LONG_APART_SECONDS };
    let step = if together { bar_out } else { bar_in / rate };
    let (start, _) = blend_of(outgoing, plan);
    let most = ((long - plan.fade_seconds) / step).round()
        .min(((plan.cue_seconds - top + 0.05) / (step * rate)).floor())
        .min(((start - not_before - 2.0) / step).floor());
    for bars in (1..=most.max(0.0) as usize).rev() {
        let by = bars as f64 * step;
        let moved = TransitionPlan {
            cue_seconds: (plan.cue_seconds - by * rate).max(0.0), fade_seconds: plan.fade_seconds + by,
            bass_swap_fraction: (plan.bass_swap_fraction * plan.fade_seconds + by) / (plan.fade_seconds + by),
            outgoing_hold_seconds: if plan.outgoing_hold_seconds > 0.0 { plan.outgoing_hold_seconds + by } else { 0.0 },
            ..plan.clone()
        };
        if apart(&moved) <= MAX_CROSSED_SECONDS && !quiet(&moved) { *plan = moved; return }
    }
}
