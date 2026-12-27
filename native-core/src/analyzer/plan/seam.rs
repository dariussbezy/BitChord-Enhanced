//! Where a pair is best joined: which bar the outgoing record leaves on, which
//! bar the incoming one is entered at, and for how long both play.
//!
//! The ordinary planner joins the end of one record to the beginning of the
//! next. That is where most pairs belong, but not all: a record whose last half
//! minute only repeats itself is better left after its last chorus, and one that
//! takes forty seconds to begin is better entered where it does begin. This
//! compares every sensible exit with every sensible entry by what a listener
//! would hear, the ordinary join included, and says so only when another one is
//! clearly better.
//!
//! What is weighed, on both records' own bars:
//!
//! - two voices at once, a line cut off in the middle, a line come upon in the
//!   middle;
//! - whether the outgoing has just finished something and the incoming is about
//!   to begin something: a section's edge, a phrase's, the first sung line;
//! - whether the energy carries over, with no hole in between;
//! - how much music nobody gets to hear, sung music most of all.

use super::analysis::Analysis;
use super::cue::{beat_seconds_of, incoming_entry};
use super::edges::{assess, content_end_of, normalized_tempo_ratio, transparent_playback_rate};
use super::key::{key_distance, trusted_key};
use super::technique::loud_reference;
use super::{MAX_BEATMATCH_STRETCH, UNSUNG_THRESHOLD, VOCAL_ACTIVE_THRESHOLD};
use super::analysis::Tier;
use crate::mixer::TransitionPlan;

/// The most either record may lose to a join, by its own clock: a song is
/// entered at 0:25 at the latest, and left 25 seconds before its end at the
/// earliest.
const MAX_LEFT_OUT_SECONDS: f64 = 25.0;
/// For how long both may be singing at once. Nothing but what the ear for
/// voices gets wrong: one sings over the other's music, never over its words.
const MAX_BOTH_SINGING_SECONDS: f64 = 0.5;
/// The shortest crossing there is, for two songs that sing to the very end and
/// from the very beginning.
const SHORTEST_CROSSING_SECONDS: f64 = 0.8;
/// How much singing may still be to come where a song is left, or have gone by
/// where one is entered: none, but for what the ear for voices gets wrong. A long
/// ending without a voice is a fine place to leave from. A break before the next
/// line is not, however well the two songs would fit there.
const MAX_SUNG_LEFT_OUT_SECONDS: f64 = 1.5;
/// The same where the song's own lyric says when it is sung.
const MAX_SUNG_BY_LYRIC_LEFT_OUT_SECONDS: f64 = 0.7;
/// How much of what is left out may be a guess when all is said. Voices are
/// looked for in the rest first.
const MAX_UNHEARD_LEFT_OUT_SECONDS: f64 = 1.5;
/// How much of it may be one while looking for a join: what one more listen
/// covers. It decides nothing before that listen.
const MAX_UNHEARD_WHILE_LOOKING_SECONDS: f64 = 20.0;
/// How much worse a join may be otherwise, and still be taken for the words it
/// keeps.
const WORTH_OF_WORDS: f64 = 0.8;
/// The share of a record that has to be heard before it may be left.
const MIN_HEARD_FRACTION: f64 = 0.5;
const MIN_HEARD_SECONDS: f64 = 60.0;
/// What is left of the incoming after the join.
const MIN_REMAINING_SECONDS: f64 = 60.0;
/// How much better than the ordinary join another has to be, and how much when
/// the voices around it were only guessed at.
const BETTER: f64 = 0.15;
const BETTER_UNSURE: f64 = 0.8;

/// One join, in each record's own seconds.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Seam {
    /// The blend, on the outgoing record.
    pub(super) start: f64,
    pub(super) end: f64,
    /// Where the incoming is entered as the blend begins.
    pub(super) entry: f64,
    pub(super) score: f64,
}

impl Seam {
    pub(super) fn fade(&self) -> f64 {
        self.end - self.start
    }

    /// The seconds of each record whose voices decide about it.
    pub(super) fn windows(&self) -> ((f64, f64), (f64, f64)) {
        let fade = self.fade();
        ((self.start - 2.0, self.end + 3.0), ((self.entry - 3.0).max(0.0), self.entry + fade + 8.0))
    }
}

/// A record as the search sees it: sums over its curves, so that the mean of
/// any stretch is two lookups, and its bars.
struct Record<'a> {
    analysis: &'a Analysis,
    times: Vec<f64>,
    energy: Vec<f64>,
    low: Vec<f64>,
    sung: Vec<f64>,
    /// 1 where nobody has listened for a voice.
    unheard: Vec<f64>,
    bars: Vec<f64>,
    /// For every bar, how much changes there, 0 to 1.
    change: Vec<f64>,
    /// Which bars begin a phrase of eight, as an offset.
    phase: usize,
    beat: f64,
    end: f64,
}

impl<'a> Record<'a> {
    fn new(analysis: &'a Analysis) -> Option<Self> {
        let curve = &analysis.energy_curve;
        let loud = loud_reference(analysis).filter(|v| *v > 0.0)?;
        let beat = beat_seconds_of(analysis);
        if curve.len() < 60 || analysis.vocal_activity_mask.len() != curve.len() || beat <= 0.0 {
            return None;
        }
        let end = content_end_of(analysis);
        let bars: Vec<f64> = analysis
            .downbeats
            .iter()
            .copied()
            .filter(|t| t.is_finite() && *t >= 0.0 && *t <= end + 0.05)
            .collect();
        if bars.len() < 24 || bars.windows(2).any(|w| w[1] <= w[0]) {
            return None;
        }
        let sums = |value: &dyn Fn(usize) -> f64| {
            let mut total = 0.0;
            std::iter::once(0.0)
                .chain((0..curve.len()).map(|i| {
                    let v = value(i);
                    total += if v.is_finite() { v } else { 0.0 };
                    total
                }))
                .collect::<Vec<f64>>()
        };
        let has_low = analysis.low_energy_curve.len() == curve.len();
        let mut record = Record {
            analysis,
            times: curve.iter().map(|p| p.time).collect(),
            energy: sums(&|i| (curve[i].energy / loud).min(1.3)),
            low: sums(&|i| if has_low { analysis.low_energy_curve[i].energy.min(1.3) } else { 0.0 }),
            // Where nobody listened it is as likely as not.
            sung: sums(&|i| {
                if !analysis.hears_voices_at(curve[i].time) { return 0.5 }
                f64::from(analysis.vocal_activity_mask[i] >= VOCAL_ACTIVE_THRESHOLD)
            }),
            unheard: sums(&|i| f64::from(!analysis.hears_voices_at(curve[i].time))),
            bars,
            change: Vec::new(),
            phase: 0,
            beat,
            end,
        };
        record.measure_changes();
        Some(record)
    }

    fn mean(&self, sums: &[f64], from: f64, until: f64) -> f64 {
        let a = self.times.partition_point(|t| *t < from);
        let b = self.times.partition_point(|t| *t < until).max(a + 1).min(self.times.len());
        if a >= b { return 0.0 }
        (sums[b] - sums[a]) / (b - a) as f64
    }

    fn energy(&self, from: f64, until: f64) -> f64 { self.mean(&self.energy, from, until) }
    fn sung(&self, from: f64, until: f64) -> f64 { self.mean(&self.sung, from, until) }

    fn bar(&self) -> f64 { 4.0 * self.beat }

    /// Whether the stretch can go unheard without a song losing its words, when
    /// up to `unknown` seconds of it are only guessed at.
    fn spare(&self, from: f64, until: f64, unknown: f64) -> bool {
        let long = until - from;
        if long < 1.5 { return true }
        let unheard = self.mean(&self.unheard, from, until) * long;
        // Half of what is not known was counted as sung.
        let sung = self.sung(from, until) * long - 0.5 * unheard;
        let most = if self.analysis.voice_from_lyric { MAX_SUNG_BY_LYRIC_LEFT_OUT_SECONDS } else { MAX_SUNG_LEFT_OUT_SECONDS };
        sung <= most && unheard <= unknown
    }

    fn measure_changes(&mut self) {
        let four = 4.0 * self.bar();
        let raw: Vec<f64> = self.bars.iter().map(|&t| {
            let differ = |sums: &[f64]| {
                (self.mean(sums, t, t + four) - self.mean(sums, t - four, t)).abs()
            };
            differ(&self.energy) + 0.6 * differ(&self.low) + 0.4 * differ(&self.sung)
        }).collect();
        let mut sorted = raw.clone();
        sorted.sort_by(f64::total_cmp);
        let top = sorted[(sorted.len() - 1) * 9 / 10].max(0.12);
        let near = |t: f64| self.analysis.section_boundaries.iter()
            .any(|b| (b - t).abs() <= self.bar() * 0.6);
        self.change = self.bars.iter().zip(&raw)
            .map(|(&t, v)| ((v / top).min(1.0) + if near(t) { 0.25 } else { 0.0 }).min(1.0))
            .collect();
        self.phase = (0..8).max_by(|&a, &b| {
            let weight = |p: usize| self.change.iter().enumerate()
                .map(|(i, c)| match (i + 8 - p) % 8 { 0 => c * c, 4 => 0.5 * c * c, _ => 0.0 })
                .sum::<f64>();
            weight(a).total_cmp(&weight(b))
        }).unwrap_or(0);
    }

    fn nearest(&self, t: f64) -> usize {
        let at = self.bars.partition_point(|b| *b < t);
        if at == 0 { return 0 }
        if at == self.bars.len() || t - self.bars[at - 1] <= self.bars[at] - t { at - 1 } else { at }
    }

    /// How much of a boundary `t` is: 0 between bars, up to 1 where a phrase of
    /// eight begins.
    fn phrase(&self, t: f64) -> f64 {
        let bar = self.nearest(t);
        if (self.bars[bar] - t).abs() > self.beat * 0.5 { return 0.0 }
        match (bar + 8 - self.phase) % 8 { 0 => 1.0, 4 => 0.7, 2 | 6 => 0.35, _ => 0.1 }
    }

    fn changes(&self, t: f64) -> f64 {
        let bar = self.nearest(t);
        if (self.bars[bar] - t).abs() > self.beat { 0.0 } else { self.change[bar] }
    }

    /// Whether somebody is in the middle of a line at `t`.
    fn mid_line(&self, t: f64) -> bool {
        let reach = (1.5 * self.beat).max(0.7);
        self.sung(t - reach, t) > 0.6 && self.sung(t, t + reach) > 0.6
    }

    /// The last moment up to `t` that the record does something: somebody sings,
    /// or it is near its own level.
    fn busy_until(&self, t: f64) -> f64 {
        let at = self.times.partition_point(|v| *v < t);
        (0..at).rev().find(|&i| self.busy(i)).map_or(0.0, |i| self.times[i])
    }

    /// The first moment from `t` on that it does.
    fn busy_from(&self, t: f64) -> f64 {
        let at = self.times.partition_point(|v| *v < t);
        (at..self.times.len()).find(|&i| self.busy(i)).map_or(self.end, |i| self.times[i])
    }

    fn busy(&self, at: usize) -> bool {
        self.sung[at + 1] - self.sung[at] > 0.75 || self.energy[at + 1] - self.energy[at] >= 0.6
    }

    /// The first sung line from `t` on.
    fn first_sung(&self, t: f64) -> Option<f64> {
        let mut at = self.times.partition_point(|v| *v < t);
        while at < self.times.len() {
            if self.sung[at + 1] - self.sung[at] > 0.75 && self.sung(self.times[at], self.times[at] + 1.0) > 0.6 {
                return Some(self.times[at]);
            }
            at += 1;
        }
        None
    }
}

/// What the pair allows, whichever bars it is joined at.
struct Pair<'a> {
    out: Record<'a>,
    inc: Record<'a>,
    /// Both beats can be kept together for as long as wanted.
    locked: bool,
    rate: f64,
    clashing_keys: bool,
    /// The first music of the incoming.
    top: f64,
}

impl Pair<'_> {
    /// How the join would sound. Around zero for one with nothing for or
    /// against it.
    fn score(&self, start: f64, end: f64, entry: f64) -> f64 {
        let (out, inc) = (&self.out, &self.inc);
        let fade = (end - start).max(0.1);
        let arrival = entry + fade * self.rate;
        let ends = out.end - end < 1.5;
        let mut score = 0.0;

        // The outgoing: has it just finished something?
        let before = out.energy(end - 4.0 * out.bar(), end);
        let after = if ends { 0.0 } else { out.energy(end, end + 4.0 * out.bar()) };
        score += 0.55 * (before - after).clamp(-0.4, 0.8);
        score += 0.25 * out.phrase(end) + if ends { 0.15 } else { 0.25 * out.changes(end) };
        if !ends && out.mid_line(end) { score -= 1.0 }
        score -= 0.7 * out.sung(start + fade * 0.5, end);
        score += 0.15 * out.phrase(start);

        // The incoming: is it about to begin something?
        let rise = inc.energy(arrival, arrival + 4.0 * inc.bar())
            - inc.energy((arrival - 4.0 * inc.bar()).max(self.top), arrival);
        score += 0.6 * rise.clamp(-0.4, 0.8) + 0.3 * inc.changes(arrival) + 0.3 * inc.phrase(arrival);
        score += 0.2 * inc.phrase(entry);
        if entry > self.top + 0.5 && inc.mid_line(entry) { score -= 1.6 }
        score -= 0.9 * inc.sung(entry, entry + fade * self.rate * 0.6);
        if let Some(voice) = inc.first_sung(entry) {
            let wait = voice - arrival;
            if wait >= -inc.bar() && wait <= 8.0 * inc.bar() { score += 0.35 }
        }

        // The two together.
        let steps = 12;
        let (mut both, mut hole) = (0, 0.0f64);
        let level = out.energy(start - 4.0 * out.bar(), start);
        let next = inc.energy(arrival, arrival + 8.0 * inc.bar());
        for step in 0..steps {
            let (a, b) = (step as f64 / steps as f64, (step + 1) as f64 / steps as f64);
            let (oa, ob) = (start + a * fade, start + b * fade);
            let (ia, ib) = (entry + a * fade * self.rate, entry + b * fade * self.rate);
            if out.sung(oa, ob) > 0.5 && inc.sung(ia, ib) > 0.5 { both += 1 }
            let t = (a + b) * 0.25 * std::f64::consts::PI;
            let sound = ((out.energy(oa, ob) * t.cos()).powi(2) + (inc.energy(ia, ib) * t.sin()).powi(2)).sqrt();
            hole = hole.max(0.6 * level.min(next) - sound);
        }
        score -= 2.4 * both as f64 / steps as f64;
        score -= 1.4 * hole.max(0.0);
        score -= 0.8 * (level - next - 0.15).max(0.0);

        // For how long. Beats that stay together may be heard together; others
        // only for as long as it takes.
        let bars = fade / out.bar();
        score += if self.locked { 0.35 * (bars / 8.0).min(1.0) } else { -0.05 * (bars - 2.0).max(0.0) };
        if self.clashing_keys { score -= 0.05 * bars }

        // Waiting: one record with nothing more to say and the other not yet.
        let waiting = start + (inc.busy_from(entry) - entry) / self.rate - out.busy_until(end);
        score -= 0.03 * (waiting - 4.0 * out.bar()).clamp(0.0, 30.0);

        // What nobody gets to hear.
        let lost = |seconds: f64| 0.004 * seconds + 0.012 * (seconds - 25.0).max(0.0);
        let left = (out.end - end).max(0.0);
        let skipped = (entry - self.top).max(0.0);
        score -= lost(left) + if left > 1.5 { 0.008 * left * out.sung(end, out.end) } else { 0.0 };
        score -= lost(skipped) + if skipped > 1.0 { 0.026 * skipped * inc.sung(self.top, entry) } else { 0.0 };
        score
    }

    fn best(&self, not_before: f64, unknown: f64) -> Option<Seam> {
        let (out, inc) = (&self.out, &self.inc);
        let heard = (out.end * MIN_HEARD_FRACTION).max(MIN_HEARD_SECONDS);
        let deepest = latest_entry(inc.analysis);
        let earliest = earliest_leave(out.analysis);
        let lengths: &[usize] = if self.locked { &[4, 8, 16] } else { &[2, 3, 4] };
        let entries: Vec<f64> = inc.bars.iter().copied()
            .filter(|t| *t >= self.top - 0.05 && *t <= deepest && inc.spare(self.top, *t, unknown))
            .collect();
        let mut best: Option<Seam> = None;
        for (index, &end) in out.bars.iter().enumerate() {
            if end < heard || end < earliest - 0.05 || !out.spare(end, out.end, unknown) { continue }
            for &bars in lengths {
                let Some(start) = index.checked_sub(bars).map(|i| out.bars[i]) else { continue };
                let fade = end - start;
                let longest = if self.locked { super::LONG_BLEND_SECONDS } else { super::AUTO_TRANSITION_MAX_SECONDS };
                if start < not_before || fade > longest || fade < 2.5 { continue }
                for &entry in &entries {
                    if entry + fade + MIN_REMAINING_SECONDS > inc.end { break }
                    let score = self.score(start, end, entry);
                    if best.is_none_or(|b| score > b.score)
                        && singing_together(out.analysis, inc.analysis, (start, end), entry, self.rate) <= MAX_BOTH_SINGING_SECONDS
                    {
                        best = Some(Seam { start, end, entry, score });
                    }
                }
            }
        }
        best
    }
}

fn pair<'a>(outgoing: &'a Analysis, incoming: &'a Analysis) -> Option<Pair<'a>> {
    let tier = assess(outgoing, incoming);
    if matches!(tier, Tier::Plain) { return None }
    let rate = matches!(tier, Tier::Beatmatched)
        .then(|| transparent_playback_rate(outgoing.bpm, incoming.bpm, MAX_BEATMATCH_STRETCH))
        .flatten();
    Some(Pair {
        out: Record::new(outgoing)?,
        inc: Record::new(incoming)?,
        locked: rate.is_some() && (1.0 - normalized_tempo_ratio(outgoing.bpm, incoming.bpm)).abs() <= 0.05,
        rate: rate.unwrap_or(1.0),
        clashing_keys: key_distance(&trusted_key(outgoing), &trusted_key(incoming)).is_some_and(|d| d > 4),
        top: incoming.audible_start_time.max(0.0).min(incoming_entry(incoming)),
    })
}

/// The ordinary join of a pair beside the best one found.
#[derive(Clone, Copy, Debug)]
pub(super) struct Compared {
    pub(super) ordinary: Seam,
    pub(super) best: Seam,
    /// The ordinary one goes while there are words to come.
    pub(super) loses_words: bool,
    /// The ordinary one is no join at all, see [`allowed`].
    pub(super) forbidden: bool,
}

impl Compared {
    /// The stretches of each record whose voices decide between the two and
    /// were not listened to yet.
    pub(super) fn unheard(&self, outgoing: &Analysis, incoming: &Analysis) -> (Vec<(f64, f64)>, Vec<(f64, f64)>) {
        let (mut out, mut inc) = (Vec::new(), Vec::new());
        // The ordinary one first: it is what the other has to beat.
        for seam in [self.ordinary, self.best].iter().filter(|s| s.score.is_finite()) {
            let (leaving, entering) = seam.windows();
            if !outgoing.hears_voices(leaving) { out.push(leaving) }
            if !incoming.hears_voices(entering) { inc.push(entering) }
        }
        // And all that the best would leave out: a voice there rules it out.
        if self.best.score > self.ordinary.score {
            out.extend(outgoing.not_listened_to(self.best.end, outgoing.duration));
            inc.extend(incoming.not_listened_to(0.0, self.best.entry));
        }
        (out, inc)
    }

    /// The best join, when it is worth more than the ordinary one by enough.
    pub(super) fn better(&self, sure: bool) -> Option<Seam> {
        let gain = self.best.score - self.ordinary.score;
        if sure && self.forbidden { return Some(self.best) }
        // Better a plainer join than one that takes the last words away.
        if sure && self.loses_words && gain >= -WORTH_OF_WORDS { return Some(self.best) }
        (gain >= if sure { BETTER } else { BETTER_UNSURE }).then_some(self.best)
    }
}

/// Weighs the join `plan` makes against every other. `None` when too little is
/// known of either record. `not_before` is where the listener has got to in the
/// outgoing. While `looking`, a join may leave out what nobody has listened to
/// yet; see [`Compared::unheard`].
pub(super) fn compare(
    outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan, not_before: f64, looking: bool,
) -> Option<Compared> {
    let pair = pair(outgoing, incoming)?;
    let end = if plan.transition_end_seconds > 0.0 { plan.transition_end_seconds } else { pair.out.end };
    let start = (end - plan.fade_seconds).max(0.0);
    let score = if start < not_before { f64::NEG_INFINITY } else { pair.score(start, end, plan.cue_seconds) };
    // Only what was heard: a guess is no reason to go elsewhere.
    let loses_words = outgoing.hears_voices((end, pair.out.end)) && !pair.out.spare(end, pair.out.end, f64::INFINITY);
    let found = Compared {
        loses_words,
        forbidden: !allowed(outgoing, incoming, plan),
        ordinary: Seam { start, end, entry: plan.cue_seconds, score },
        best: pair.best(not_before, if looking { MAX_UNHEARD_WHILE_LOOKING_SECONDS } else { MAX_UNHEARD_LEFT_OUT_SECONDS })?,
    };
    log::info!("automix seam: {found:?}");
    Some(found)
}

/// The earliest a record may be left, by its own clock.
pub(super) fn earliest_leave(analysis: &Analysis) -> f64 {
    (analysis.duration - MAX_LEFT_OUT_SECONDS).min(super::edges::content_end_of(analysis)).max(0.0)
}

/// The latest one may be entered. One that is silent for longer than that is
/// entered where it begins.
pub(super) fn latest_entry(analysis: &Analysis) -> f64 {
    MAX_LEFT_OUT_SECONDS
        .max(analysis.audible_start_time)
        .min(crate::mixer::max_mix_in_depth(analysis.duration))
}

/// Whether somebody was heard singing at `t`. What nobody listened to says
/// nothing. `least` is how sure the ear for voices has to be.
fn heard_singing(analysis: &Analysis, t: f64, least: f64) -> bool {
    let (curve, mask) = (&analysis.energy_curve, &analysis.vocal_activity_mask);
    if curve.is_empty() || curve.len() != mask.len() || t < curve[0].time - 0.5 { return false }
    let at = curve.partition_point(|p| p.time <= t).saturating_sub(1);
    mask[at] >= least && analysis.hears_voices_at(curve[at].time)
}

/// How many seconds of a blend have a voice in both records. A voice that may
/// be one counts: a missed one is two people singing at once, a false one only
/// a shorter blend.
pub(super) fn singing_together(
    outgoing: &Analysis, incoming: &Analysis, (start, end): (f64, f64), entry: f64, rate: f64,
) -> f64 {
    const STEP: f64 = 0.1;
    let rate = if rate.is_finite() && rate > 0.0 { rate } else { 1.0 };
    let steps = ((end - start) / STEP).max(0.0) as usize;
    (0..steps)
        .map(|i| (i as f64 + 0.5) * STEP)
        .filter(|at| heard_singing(outgoing, start + at, UNSUNG_THRESHOLD) && heard_singing(incoming, entry + at * rate, UNSUNG_THRESHOLD))
        .count() as f64 * STEP
}

/// Seconds of a stretch that somebody was heard singing in.
pub(super) fn sung_seconds(analysis: &Analysis, from: f64, until: f64) -> f64 {
    const STEP: f64 = 0.1;
    let steps = ((until - from) / STEP).max(0.0) as usize;
    (0..steps).filter(|i| heard_singing(analysis, from + (*i as f64 + 0.5) * STEP, VOCAL_ACTIVE_THRESHOLD)).count() as f64 * STEP
}

/// A plan's blend on the outgoing record.
fn blend_of(outgoing: &Analysis, plan: &TransitionPlan) -> (f64, f64) {
    let end = if plan.transition_end_seconds > 0.0 { plan.transition_end_seconds } else { super::edges::content_end_of(outgoing) };
    ((end - plan.fade_seconds).max(0.0), end)
}

/// What no join may do, however well it fits: put a voice over a voice, or
/// leave out more of a song than the listener agreed to.
pub(super) fn allowed(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> bool {
    let (start, end) = blend_of(outgoing, plan);
    // Its loops were looked for where nobody sings, and go round.
    let loops = plan.loopmix_total_bars > 0;
    (loops || end >= earliest_leave(outgoing) - 0.05)
        && plan.cue_seconds <= latest_entry(incoming) + 0.05
        && (loops || singing_together(outgoing, incoming, (start, end), plan.cue_seconds, plan.playback_rate) <= MAX_BOTH_SINGING_SECONDS)
}

/// A join that does neither, for a pair whose own does. The incoming begins
/// under the outgoing's last words for as long as it has music without a voice
/// to give them, and where it has none waits until they are over.
pub(super) fn apart(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan, not_before: f64) -> Seam {
    const STEP: f64 = 0.1;
    let over = super::edges::content_end_of(outgoing);
    let earliest = earliest_leave(outgoing).max(not_before).min(over);
    let last = (0..(over / STEP) as usize).rev().map(|i| i as f64 * STEP)
        .find(|t| heard_singing(outgoing, *t, UNSUNG_THRESHOLD)).map_or(0.0, |t| t + STEP);
    let top = incoming.audible_start_time.max(0.0).min(latest_entry(incoming));
    // How much music there is from `from` on before anybody sings.
    let lead = |from: f64| {
        (0..400).map(|i| i as f64 * STEP).find(|at| heard_singing(incoming, from + at, UNSUNG_THRESHOLD)).unwrap_or(40.0)
    };
    let wanted = plan.fade_seconds.clamp(4.0, super::AUTO_TRANSITION_MAX_SECONDS);
    // Where it was to be entered, unless that skips a word or leaves too
    // little music ahead of the voice.
    let own = plan.cue_seconds;
    let entry = if own >= top && own <= latest_entry(incoming)
        && sung_seconds(incoming, top, own) <= MAX_BOTH_SINGING_SECONDS && lead(own) >= lead(top).min(wanted)
    { own } else { top };
    let end = (last + 0.5 * wanted).max(earliest).min(over);
    let mut start = (end - wanted).max(last - lead(entry)).max(not_before).min(end);
    let mut end = end;
    // Nothing to give the words: the rest of the ending, if there is any.
    if end - start < wanted { end = (start + wanted).min(over) }
    if let Some(bar) = outgoing.downbeats.iter().copied().find(|t| *t >= start - 0.05 && *t <= end - 2.0) { start = bar }
    start = start.min(end - SHORTEST_CROSSING_SECONDS).max(0.0);
    Seam { start, end, entry, score: 0.0 }
}

/// Where the last word is over, when a record left at `from` still had some to
/// come. For the pairs too little is known of to weigh one join against another.
pub(super) fn last_word_after(analysis: &Analysis, from: f64) -> Option<f64> {
    let (curve, mask) = (&analysis.energy_curve, &analysis.vocal_activity_mask);
    let end = super::edges::content_end_of(analysis);
    if curve.len() != mask.len() || !analysis.hears_voices((from, end)) { return None }
    let (mut sung, mut last) = (0.0, from);
    for (pair, voice) in curve.windows(2).zip(mask) {
        if pair[0].time < from || *voice < VOCAL_ACTIVE_THRESHOLD { continue }
        sung += (pair[1].time - pair[0].time).clamp(0.0, 1.0);
        last = pair[1].time;
    }
    let most = if analysis.voice_from_lyric { MAX_SUNG_BY_LYRIC_LEFT_OUT_SECONDS } else { MAX_SUNG_LEFT_OUT_SECONDS };
    (sung > most).then_some((last + 0.3).min(end))
}

/// How deep the sound falls while one record hands over to the other, against
/// the quieter of what stands on either side: 0 for not at all. `None` when the
/// records' levels are not known.
///
/// An effect holds the outgoing up, with the next record under it, and then
/// takes the outgoing away. Over a record that has not begun by then, that
/// leaves seconds of next to nothing.
pub(super) fn hollow(outgoing: &Analysis, incoming: &Analysis, plan: &TransitionPlan) -> Option<f64> {
    let (out, inc) = (Record::new(outgoing)?, Record::new(incoming)?);
    let end = if plan.transition_end_seconds > 0.0 { plan.transition_end_seconds } else { out.end };
    let (fade, start) = (plan.fade_seconds, end - plan.fade_seconds);
    let level = out.energy(start - 4.0 * out.bar(), start);
    let settled = plan.cue_seconds + fade * plan.playback_rate;
    let next = inc.energy(settled + 4.0, settled + 4.0 + 8.0 * inc.bar());
    let least = 0.6 * level.min(next);
    let effect = plan.effect_seconds > 0.0 && plan.outgoing_hold_seconds > 0.0;
    let under = 10f64.powf(plan.bed_gain_db / 20.0);
    let span = 1.5;
    let mut deepest = 0.0f64;
    let mut at = 0.0;
    while at < fade + 4.0 {
        let middle = at + span / 2.0;
        let (a, b) = if effect {
            let leaving = ((middle - plan.outgoing_hold_seconds) / plan.effect_seconds).clamp(0.0, 1.0);
            let risen = (middle / plan.outgoing_hold_seconds).clamp(0.0, 1.0) * under;
            ((leaving * std::f64::consts::FRAC_PI_2).cos(), risen + (1.0 - risen) * leaving)
        } else {
            let turn = (middle / fade).clamp(0.0, 1.0) * std::f64::consts::FRAC_PI_2;
            (turn.cos(), turn.sin())
        };
        let from = plan.cue_seconds + at * plan.playback_rate;
        let sound = ((a * out.energy(start + at, start + at + span)).powi(2)
            + (b * inc.energy(from, from + span)).powi(2)).sqrt();
        deepest = deepest.max((least - sound) / least.max(0.05));
        at += 0.5;
    }
    Some(deepest)
}
