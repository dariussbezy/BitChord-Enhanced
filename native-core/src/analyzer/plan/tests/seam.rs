use super::super::seam::{compare, Seam};
use super::*;

fn better_seam(out: &Analysis, inc: &Analysis, plan: &TransitionPlan, not_before: f64) -> Option<Seam> {
    compare(out, inc, plan, not_before, false)?.better(true)
}

/// A record at 120 BPM made of sections: seconds, level, and whether somebody
/// sings, in lines of six seconds with two between them.
fn record(sections: &[(f64, f64, bool)]) -> Analysis {
    let duration: f64 = sections.iter().map(|s| s.0).sum();
    let mut a = analysis(0.0, duration, (0..(duration / 2.0) as usize).map(|i| i as f64 * 2.0).collect());
    a.beat_confidence = 0.9;
    a.content_end = duration;
    a.voice_from_lyric = true;
    let mut from = 0.0;
    for &(long, level, sung) in sections {
        a.section_boundaries.push(from);
        for step in 0..(long * 4.0) as usize {
            let into = step as f64 / 4.0;
            a.energy_curve.push(audio_analysis::EnergyPoint { time: from + into, energy: level });
            a.low_energy_curve.push(audio_analysis::EnergyPoint { time: from + into, energy: level });
            a.vocal_activity_mask.push(if sung && into % 8.0 < 6.0 { 0.9 } else { 0.1 });
        }
        from += long;
    }
    a
}

fn at_the_edges(out: &Analysis, cue: f64, fade: f64) -> TransitionPlan {
    TransitionPlan { transition_end_seconds: out.duration, fade_seconds: fade, cue_seconds: cue, ..TransitionPlan::default() }
}

/// Forty seconds of the same bars after the last chorus, and a record that is
/// quiet for as long before its first line.
#[test]
fn a_long_ending_and_a_long_beginning_are_left_out() {
    let out = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (48.0, 0.35, false)]);
    let inc = record(&[(40.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
    let seam = better_seam(&out, &inc, &at_the_edges(&out, 0.0, 8.0), 0.0).expect("a better join");
    assert!((140.0..=162.0).contains(&seam.end), "{seam:?}");
    assert!((20.0..=40.0).contains(&seam.entry), "{seam:?}");
    // What the incoming begins with comes in as the outgoing leaves.
    let arrival = seam.entry + seam.fade();
    assert!((36.0..=44.0).contains(&arrival), "{seam:?}");
}

/// A short unsung ending into a short unsung beginning is what a join is for.
#[test]
fn a_pair_that_fits_at_its_edges_stays_there() {
    let out = record(&[(16.0, 0.6, false), (64.0, 0.8, true), (64.0, 1.0, true), (64.0, 1.0, true), (16.0, 0.6, false)]);
    let inc = record(&[(16.0, 0.6, false), (64.0, 1.0, true), (64.0, 0.8, true), (64.0, 1.0, true)]);
    // Moved by a phrase at most: neither loses any of its singing.
    if let Some(seam) = better_seam(&out, &inc, &at_the_edges(&out, 0.0, 16.0), 0.0) {
        assert!(seam.end >= 206.0 && seam.entry <= 10.0, "{seam:?}");
    }
}

#[test]
fn a_line_is_neither_cut_nor_come_upon() {
    let out = record(&[(16.0, 0.4, false), (120.0, 1.0, true), (56.0, 0.3, false)]);
    let inc = record(&[(8.0, 0.2, false), (40.0, 0.3, true), (120.0, 1.0, true), (32.0, 0.6, false)]);
    if let Some(seam) = better_seam(&out, &inc, &at_the_edges(&out, 0.0, 8.0), 0.0) {
        for (a, t) in [(&out, seam.end), (&inc, seam.entry)] {
            let line = |t: f64| a.vocal_activity_mask[((t * 4.0) as usize).min(a.vocal_activity_mask.len() - 1)] > 0.5;
            assert!(!(line(t - 0.6) && line(t + 0.6)), "{seam:?}");
        }
    }
}

/// What the listener has already heard is not somewhere to leave from, and at
/// least half a record is always heard.
#[test]
fn a_record_is_not_left_before_where_it_has_got_to() {
    let out = record(&[(16.0, 0.4, false), (64.0, 0.9, true), (30.0, 1.0, true), (90.0, 0.3, false)]);
    let inc = record(&[(40.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
    let plan = at_the_edges(&out, 0.0, 8.0);
    let free = better_seam(&out, &inc, &plan, 0.0).expect("a better join");
    assert!(free.end >= 100.0, "{free:?}");
    if let Some(late) = better_seam(&out, &inc, &plan, 150.0) { assert!(late.start >= 150.0, "{late:?}") }
}

/// The whole plan keeps the join it was given, whatever style it is made in.
#[test]
fn the_plan_is_made_at_the_join() {
    let mut out = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (48.0, 0.35, false)]);
    for bpm in [120.0, 97.0] {
        let mut inc = record(&[(40.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
        inc.bpm = bpm;
        out.leave_over = Some((136.0, 144.0));
        inc.enter_at = Some(32.0);
        let plan = plan_from(&out, &inc, 8.0, false);
        assert!((plan.transition_end_seconds - 144.0).abs() < 0.01, "{plan:?}");
        assert!((plan.cue_seconds - 32.0).abs() < 0.01, "{plan:?}");
        assert!((plan.fade_seconds - 8.0).abs() < 0.01, "{plan:?}");
    }
}

/// A minute of a quiet last verse is still the song, and so is one nobody
/// listened to for a voice.
#[test]
fn a_song_is_not_left_with_words_to_come() {
    let inc = record(&[(40.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
    let sung = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (56.0, 0.35, true)]);
    if let Some(seam) = better_seam(&sung, &inc, &at_the_edges(&sung, 0.0, 8.0), 0.0) {
        assert!(sung.duration - seam.end <= 3.0, "{seam:?}");
    }
    let mut unknown = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (48.0, 0.35, false)]);
    unknown.voice_from_lyric = false;
    unknown.voice_windows = vec![(100.0, 150.0)];
    if let Some(seam) = better_seam(&unknown, &inc, &at_the_edges(&unknown, 0.0, 8.0), 0.0) {
        assert!(unknown.duration - seam.end <= 2.5, "{seam:?}");
    }
}

/// A break is no ending: one short line after it, and the song stays until that
/// is sung. What follows the last line may go, however long it is.
#[test]
fn a_break_before_the_last_line_is_not_left_in() {
    let inc = record(&[(40.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
    let out = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (24.0, 0.35, false), (6.0, 0.6, true), (40.0, 0.3, false)]);
    let seam = better_seam(&out, &inc, &at_the_edges(&out, 0.0, 8.0), 0.0).expect("a better join");
    assert!(seam.end >= 173.5, "{seam:?}");
    assert!(seam.end <= 200.0, "{seam:?}");
}

/// What is left to listen to is found between the windows there are.
#[test]
fn what_nobody_listened_to_is_found() {
    let mut a = record(&[(200.0, 0.5, false)]);
    assert_eq!(a.not_listened_to(100.0, 200.0), None);
    a.voice_from_lyric = false;
    a.voice_windows = vec![(178.0, 200.0), (120.0, 142.0)];
    assert_eq!(a.not_listened_to(180.0, 200.0), None);
    assert_eq!(a.not_listened_to(165.0, 200.0), Some((165.0, 178.0)));
    let (from, until) = a.not_listened_to(130.0, 200.0).unwrap();
    assert_eq!(from, 142.0);
    assert!(until <= 164.0 && until > 160.0);
}
