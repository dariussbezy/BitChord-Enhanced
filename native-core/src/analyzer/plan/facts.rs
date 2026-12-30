//! Plans two songs from what somebody else has measured of them.
//!
//! On Android the player listens to the songs itself, through the system's
//! decoders, and knows their beats, energy and voices before a plan is asked
//! for. Here that becomes the [`Analysis`] every plan is made from, and the
//! plan comes back with its faders and filters written out, so both apps join
//! two songs by the same rules.

use std::cell::RefCell;
use std::collections::HashMap;
use std::sync::Arc;

use super::analysis::{merge_open_unmix_window, Analysis};
use super::cache::seed_sung_lines;
use super::{audio_analysis, plan_pair_with_phrase_bars, set_wishes, vocal, Wishes};
use crate::mixer::{TransitionPlan, TransitionStyle};

/// The grain a song is looked at with, about that of [`audio_analysis`].
const GRAIN: f64 = 0.25;

#[derive(Default, serde::Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Curve {
    pub start: f64,
    pub rate: f64,
    pub values: Vec<f32>,
}

#[derive(Default, serde::Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Cue {
    pub time: f64,
    pub score: f64,
    pub kind: String,
}

/// One song, in its own seconds. What is not known is left out.
#[derive(Default, serde::Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Facts {
    pub id: String,
    pub text: String,
    pub duration: f64,
    pub bpm: f64,
    pub beat_interval: f64,
    pub beat_confidence: f64,
    pub first_beat: f64,
    pub beats: Vec<f64>,
    pub downbeats: Vec<f64>,
    pub key: String,
    pub key_confidence: f64,
    pub audible_start: f64,
    pub content_end: f64,
    pub outro_start: f64,
    pub mix_in: f64,
    pub mix_out: f64,
    pub mix_in_cues: Vec<Cue>,
    pub mix_out_cues: Vec<Cue>,
    pub phrases: Vec<f64>,
    /// Time and value by turns.
    pub energy: Vec<f64>,
    pub low_energy: Vec<f64>,
    /// A guess at the voice, a value for each point of `energy`.
    pub voice_guess: Vec<f64>,
    pub voice_probability: f64,
    /// Where the ear for voices has listened, and what it heard.
    pub voices: Vec<Curve>,
    /// The seconds each line of the timed lyric begins and ends, by turns.
    pub sung: Vec<f64>,
}

#[derive(Default, serde::Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Request {
    pub outgoing: Facts,
    pub incoming: Facts,
    /// Two songs of one album, one after the other as they were put together.
    pub album: bool,
    pub free_joins: bool,
    pub may_speed_up: bool,
    /// How far the outgoing has played: nothing is planned before it.
    pub heard_until: f64,
}

/// How many moments of a blend the faders and filters are written down for.
pub const MOMENTS: usize = 129;

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Planned {
    pub style: &'static str,
    pub reason: String,
    pub start: f64,
    pub end: f64,
    pub cue: f64,
    pub rate: f64,
    pub beat: f64,
    pub bass_swap: Option<f64>,
    /// How long the incoming takes to walk back to its own tempo.
    pub glide: f64,
    /// For each moment: the incoming's and the outgoing's level, then the low
    /// pass and high pass of the outgoing and of the incoming.
    pub lanes: Vec<[f32; 6]>,
}

fn points(flat: &[f64]) -> Vec<(f64, f64)> {
    flat.chunks_exact(2).map(|p| (p[0], p[1])).filter(|p| p.0.is_finite() && p.1.is_finite()).collect()
}

/// The value of a curve at `t`, straight from one point to the next.
fn at(curve: &[(f64, f64)], t: f64) -> f64 {
    let next = curve.partition_point(|p| p.0 < t);
    match (next.checked_sub(1).map(|i| curve[i]), curve.get(next)) {
        (Some(a), Some(&b)) if b.0 > a.0 => a.1 + (b.1 - a.1) * (t - a.0) / (b.0 - a.0),
        (Some(a), None) => a.1,
        (_, Some(b)) => b.1,
        (None, None) => 0.0,
    }
}

impl Facts {
    fn analysis(&self) -> Analysis {
        let cues = |cues: &[Cue]| -> Vec<audio_analysis::MixCuePoint> {
            cues.iter().map(|c| audio_analysis::MixCuePoint { time: c.time, score: c.score, kind: c.kind.clone() }).collect()
        };
        let (energy, low) = (points(&self.energy), points(&self.low_energy));
        let guess: Vec<_> = if self.voice_guess.len() == energy.len() {
            energy.iter().zip(&self.voice_guess).map(|(p, v)| (p.0, *v)).collect()
        } else {
            Vec::new()
        };
        // The planner looks at things a bar long, and a player's curve may have
        // a point every second or two.
        let known = energy.last().map_or(0.0, |p| p.0);
        let times: Vec<f64> = if energy.len() < 2 { Vec::new() } else { (0..=(known / GRAIN) as usize).map(|i| i as f64 * GRAIN).collect() };
        let curve = |of: &[(f64, f64)]| -> Vec<audio_analysis::EnergyPoint> {
            if of.is_empty() { return Vec::new() }
            times.iter().map(|&time| audio_analysis::EnergyPoint { time, energy: at(of, time) }).collect()
        };
        let mut analysis = Analysis {
            bpm: self.bpm,
            beat_interval: self.beat_interval,
            beat_confidence: self.beat_confidence,
            first_beat: self.first_beat,
            beats: self.beats.clone(),
            downbeats: self.downbeats.clone(),
            duration: self.duration,
            key: self.key.replace('♯', "#").replace('♭', "b"),
            key_confidence: self.key_confidence,
            audible_start_time: self.audible_start,
            content_end: self.content_end,
            outro_start: self.outro_start,
            mix_in_time: self.mix_in,
            mix_out_time: self.mix_out,
            mix_in_candidates: cues(&self.mix_in_cues),
            mix_out_candidates: cues(&self.mix_out_cues),
            phrase_boundaries: self.phrases.clone(),
            energy_curve: curve(&energy),
            low_energy_curve: curve(&low),
            vocal_activity_mask: times.iter().map(|&t| at(&guess, t)).collect(),
            vocal_probability: self.voice_probability,
            analysis_source: "player".into(),
            ..Analysis::default()
        };
        for heard in &self.voices {
            // Both apps listen with the same model, a frame every 1024 samples.
            if heard.values.is_empty() || (heard.rate * vocal::HOP as f64 / vocal::SAMPLE_RATE - 1.0).abs() > 0.01 { continue }
            merge_open_unmix_window(&mut analysis, &heard.values, heard.start);
            analysis.voice_windows.push((heard.start, heard.start + heard.values.len() as f64 / heard.rate));
        }
        analysis
    }
}

thread_local! {
    static GIVEN: RefCell<HashMap<String, Arc<Analysis>>> = RefCell::new(HashMap::new());
}

/// What was given of a song, while a plan is made from given facts.
pub(super) fn given(path: &str) -> Option<Arc<Analysis>> {
    GIVEN.with(|g| g.borrow().get(path).cloned())
}

struct Giving;

impl Drop for Giving {
    fn drop(&mut self) { GIVEN.with(|g| g.borrow_mut().clear()) }
}

pub(super) fn plan(request: &Request) -> TransitionPlan {
    let (out, inc) = (&request.outgoing, &request.incoming);
    // Two rows of one song would share a name.
    let names = (format!("given:out:{}", out.id), format!("given:in:{}", inc.id));
    let _giving = Giving;
    GIVEN.with(|g| {
        let mut g = g.borrow_mut();
        g.insert(names.0.clone(), Arc::new(out.analysis()));
        g.insert(names.1.clone(), Arc::new(inc.analysis()));
    });
    seed_sung_lines(&names.0, out.sung.clone());
    seed_sung_lines(&names.1, inc.sung.clone());
    set_wishes(Wishes { free_joins: request.free_joins, may_speed_up: request.may_speed_up });
    // No effects: the player has faders and filters, and no reverb.
    plan_pair_with_phrase_bars(
        &names.0, &names.1, &out.text, &inc.text, request.album, 0.0, out.duration, inc.duration, false, "PLAYER",
        false, 0, false, || request.heard_until, |_, _, _, _| None, |_| 0.0,
    )
}

/// The pair's plan, ready to be played by faders and filters alone.
pub fn plan_given(request: &Request) -> Planned {
    let plan = plan(request);
    let end = if plan.transition_end_seconds > 0.0 { plan.transition_end_seconds } else { request.outgoing.duration };
    let start = (end - plan.fade_seconds).max(0.0);
    let ride = plan.ride_db.clamp(-6.0, 6.0);
    let mut lanes = crate::mixer::mixview::lanes(&plan, end - start, MOMENTS);
    // What the incoming starts out louder or softer by is gone when it is alone.
    for (i, lane) in lanes.iter_mut().enumerate() {
        let left = ride * (1.0 - i as f64 / (MOMENTS - 1) as f64);
        lane[0] = (lane[0] * 10f32.powf(left as f32 / 20.0)).clamp(0.0, 1.0);
    }
    Planned {
        style: if plan.one_after_the_other { "one_after_the_other" } else { plan.style.telemetry_name() },
        start,
        end,
        cue: plan.cue_seconds.max(0.0),
        rate: if plan.playback_rate.is_finite() && plan.playback_rate > 0.0 { plan.playback_rate } else { 1.0 },
        beat: if plan.style == TransitionStyle::DjBlend { plan.beat_seconds.max(request.outgoing.beat_interval) } else { 0.0 },
        bass_swap: plan.bass_swap.then_some(plan.bass_swap_fraction),
        glide: plan.post_glide_seconds,
        lanes,
        reason: plan.reason,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A song of four minutes at `bpm`, sung in the given stretches.
    fn song(id: &str, bpm: f64, sung: &[(f64, f64)]) -> Facts {
        let (long, beat) = (240.0, 60.0 / bpm);
        let rate = vocal::SAMPLE_RATE / vocal::HOP as f64;
        let voices = [(0.0, 22.0), (21.0, 45.0), (172.0, 195.0), (194.0, 217.0), (216.0, 240.0)].iter().map(|&(a, b): &(f64, f64)| Curve {
            start: a,
            rate,
            values: (0..((b - a) * rate) as usize).map(|i| {
                let t = a + i as f64 / rate;
                if sung.iter().any(|s| s.0 <= t && t < s.1) { 0.7 } else { 0.03 }
            }).collect(),
        }).collect();
        let beats: Vec<f64> = (0..(long / beat) as usize).map(|i| i as f64 * beat).collect();
        Facts {
            id: id.into(), duration: long, bpm, beat_interval: beat, beat_confidence: 0.8,
            downbeats: beats.iter().step_by(4).copied().collect(),
            phrases: beats.iter().step_by(32).copied().collect(),
            beats, key: "A minor".into(), key_confidence: 0.6, content_end: long, outro_start: 215.0, mix_out: 232.0,
            energy: (0..240).flat_map(|i| [i as f64, if i < 236 { 0.8 } else { 0.3 }]).collect(),
            voices, ..Facts::default()
        }
    }

    fn ask(outgoing: Facts, incoming: Facts) -> Request {
        Request { outgoing, incoming, free_joins: true, ..Request::default() }
    }

    /// The most two voices are heard together, as the softer of the two.
    fn together(request: &Request, plan: &Planned, out: &[(f64, f64)], inc: &[(f64, f64)]) -> f32 {
        let _ = request;
        let sung = |at: f64, by: &[(f64, f64)]| by.iter().any(|s| s.0 + 0.4 <= at && at < s.1 - 0.4);
        plan.lanes.iter().enumerate().map(|(i, lane)| {
            let t = (plan.end - plan.start) * i as f64 / (MOMENTS - 1) as f64;
            if sung(plan.start + t, out) && sung(plan.cue + t * plan.rate, inc) { lane[0].min(lane[1]) } else { 0.0 }
        }).fold(0.0, f32::max)
    }

    #[test]
    fn two_voices_are_never_heard_together() {
        let ends = [vec![(10.0, 239.0)], vec![(10.0, 228.0)], vec![(12.0, 205.0)], vec![(12.0, 200.0), (224.0, 231.0)]];
        let begins = [vec![(0.0, 230.0)], vec![(4.0, 230.0)], vec![(15.0, 230.0)], vec![(30.0, 220.0)]];
        for out in &ends {
            for inc in &begins {
                for bpm in [120.0, 124.0, 97.0] {
                    let request = ask(song("a", 120.0, out), song("b", bpm, inc));
                    let plan = plan_given(&request);
                    let heard = together(&request, &plan, out, inc);
                    assert!(heard < 0.38, "{out:?} {inc:?} {bpm}: {heard} {} {}", plan.style, plan.reason);
                    assert!(plan.end > 199.0 && plan.cue <= 40.5, "{} {} {}", plan.end, plan.cue, plan.reason);
                    assert!(plan.end - plan.start > 1.9, "{}", plan.end - plan.start);
                    assert!(plan.rate <= 1.0005, "{}", plan.rate);
                }
            }
        }
    }

    /// Whoever sings how close to the edges, nothing comes or goes at once: a
    /// record takes its time to come up, and a last word is left a moment where
    /// there is music for it.
    #[test]
    fn no_join_is_abrupt() {
        for tail in [0.0, 1.0, 2.0, 3.5, 6.0, 12.0, 30.0] {
            for lead in [0.0, 0.5, 1.4, 3.0, 8.0, 20.0] {
                for bpm in [120.0, 97.0] {
                    let (out, inc) = (vec![(10.0, 238.0 - tail)], vec![(lead, 230.0)]);
                    let mut first = song("a", 120.0, &out);
                    first.content_end = 238.0;
                    let request = ask(first, song("b", bpm, &inc));
                    let plan = plan_given(&request);
                    let (long, step) = (plan.end - plan.start, (plan.end - plan.start) / (MOMENTS - 1) as f64);
                    let above = |side: usize, level: f32| plan.lanes.iter().filter(|l| l[side] > level).count() as f64 * step;
                    let came = above(0, 0.18) - above(0, 0.89);
                    let went = above(1, 0.18) - above(1, 0.89);
                    let breath = plan.start + (lead - plan.cue).max(0.0) / plan.rate - out[0].1;
                    let said = format!("tail {tail} lead {lead} bpm {bpm}: {long:.1} s, came in {came:.1}, went in {went:.1}, breath {breath:.1} {} {}", plan.style, plan.reason);
                    assert!(long >= 2.4 && came >= 0.7 && went >= 1.0, "{said}");
                    assert!(together(&request, &plan, &out, &inc) < 0.38, "{said}");
                }
            }
        }
    }

    #[test]
    fn songs_of_one_tempo_are_blended_where_nobody_sings() {
        let plan = plan_given(&ask(song("a", 120.0, &[(12.0, 205.0)]), song("b", 120.0, &[(20.0, 220.0)])));
        assert!(plan.end - plan.start > 5.0, "{} {}", plan.style, plan.reason);
        assert_eq!(plan.lanes.len(), MOMENTS);
        assert!(plan.lanes[0][0] < 0.1 && plan.lanes[0][1] > 0.99, "{:?}", plan.lanes[0]);
        assert!(plan.lanes[MOMENTS - 1][0] > 0.99 && plan.lanes[MOMENTS - 1][1] < 0.02);
    }

    #[test]
    fn a_song_nobody_has_listened_to_comes_after_the_other() {
        let unheard = Facts { id: "b".into(), duration: 200.0, ..Facts::default() };
        let plan = plan_given(&ask(song("a", 120.0, &[(10.0, 239.0)]), unheard));
        assert_eq!(plan.style, "one_after_the_other");
        assert!(plan.cue == 0.0 && plan.end > 230.0);
    }

    #[test]
    fn nothing_is_planned_before_what_was_heard() {
        let mut request = ask(song("a", 120.0, &[(12.0, 200.0)]), song("b", 120.0, &[(20.0, 220.0)]));
        request.heard_until = 228.0;
        let plan = plan_given(&request);
        assert!(plan.start >= 227.0 || plan.end >= 235.0, "{} {}", plan.start, plan.end);
    }
}
