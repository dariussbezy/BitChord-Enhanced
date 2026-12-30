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
    // As much of either as may be.
    assert!((151.9..=165.0).contains(&seam.end), "{seam:?}");
    assert!((15.0..=40.0).contains(&seam.entry), "{seam:?}");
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

/// Two songs that sing at their edges are never heard singing together, and
/// neither loses more than 40 seconds or a word.
#[test]
fn one_voice_at_a_time() {
    use super::super::seam::{allowed, apart, sung_seconds};
    use super::super::voices::{crossed, lead};
    let sings_out = record(&[(16.0, 0.6, false), (184.0, 1.0, true)]);
    let ending = record(&[(16.0, 0.6, false), (160.0, 1.0, true), (40.0, 0.5, false)]);
    let sings_in = record(&[(160.0, 1.0, true), (40.0, 0.6, false)]);
    let intro = record(&[(12.0, 0.6, false), (160.0, 1.0, true), (30.0, 0.6, false)]);
    let long_intro = record(&[(60.0, 0.5, false), (140.0, 1.0, true)]);
    for (out, inc) in [&sings_out, &ending].iter().flat_map(|o| [&sings_in, &intro, &long_intro].map(|i| (*o, i))) {
        for (cue, fade) in [(0.0, 8.0), (0.0, 16.0), (14.0, 12.0), (40.0, 8.0)] {
            let plan = at_the_edges(out, cue, fade);
            if allowed(out, inc, &plan) { continue }
            let seam = apart(out, inc, &plan, 0.0);
            let mut plan = TransitionPlan {
                fade_seconds: seam.fade(), transition_end_seconds: seam.end, cue_seconds: seam.entry, ..plan
            };
            let both = crossed(out, inc, &plan);
            assert!(both <= 0.55, "{both} s crossed: {seam:?}");
            assert!(seam.fade() >= 0.45 && seam.fade() <= 12.05, "{seam:?}");
            // The words are at full level, and the next ones come in to one.
            lead(out, inc, &mut plan, 0.0);
            assert!(crossed(out, inc, &plan) <= both + 0.01 , "{plan:?}");
            assert!(out.duration - seam.end <= 40.1 && seam.entry <= 40.1, "{seam:?}");
            assert!(sung_seconds(out, seam.end, out.duration) <= 0.5, "{seam:?}");
            assert!(sung_seconds(inc, 0.0, seam.entry) <= 0.5, "{seam:?}");
        }
    }
    // An intro is there to be sung over.
    let seam = apart(&sings_out, &intro, &at_the_edges(&sings_out, 0.0, 16.0), 0.0);
    assert!(seam.fade() >= 6.0, "{seam:?}");
}

#[test]
fn no_more_than_40_seconds_are_left_out() {
    let out = record(&[(16.0, 0.4, false), (64.0, 0.7, true), (64.0, 1.0, true), (60.0, 0.35, false)]);
    let inc = record(&[(60.0, 0.2, false), (64.0, 1.0, true), (64.0, 0.8, true), (32.0, 1.0, true)]);
    let seam = better_seam(&out, &inc, &at_the_edges(&out, 0.0, 8.0), 0.0).expect("a better join");
    assert!(out.duration - seam.end <= 40.05 && seam.entry <= 40.05, "{seam:?}");
}

/// What nobody has listened to counts as sung, a lyric is no reason not to
/// listen, and voices that take turns are together too.
#[test]
fn a_voice_waits_for_the_last_word_of_the_other() {
    use super::super::seam::allowed;
    let out = record(&[(16.0, 0.6, false), (160.0, 1.0, true), (24.0, 0.8, false)]);
    let inc = record(&[(16.0, 0.6, false), (160.0, 1.0, true)]);
    let fits = at_the_edges(&out, 0.0, 14.0);
    assert!(allowed(&out, &inc, &fits));
    let unheard = |known: &Analysis| Analysis { voice_from_lyric: false, ..known.clone() };
    assert!(allowed(&unheard(&out), &inc, &fits), "the incoming is known to have no voice there");
    assert!(!allowed(&unheard(&out), &unheard(&inc), &fits));
    // The outgoing has one more shout after the incoming has begun to sing.
    let mut shout = out.clone();
    let late = at_the_edges(&out, 8.0, 14.0);
    let start = late.transition_end_seconds - late.fade_seconds;
    assert!(allowed(&shout, &inc, &late));
    for (point, value) in shout.energy_curve.iter().zip(&mut shout.vocal_activity_mask) {
        if (start + 11.0..start + 12.0).contains(&point.time) { *value = 0.9 }
    }
    assert!(!allowed(&shout, &inc, &late));
    shout.voice_from_lyric = true;
    shout.voice_windows.clear();
    assert!(shout.unlistened(start, late.transition_end_seconds).is_some());
}

/// No effect lies over the incoming's first words.
#[test]
fn an_effect_is_over_before_the_next_voice() {
    use super::super::seam::allowed;
    let out = record(&[(16.0, 0.6, false), (160.0, 1.0, true), (24.0, 0.8, false)]);
    let inc = record(&[(6.0, 0.6, false), (160.0, 1.0, true)]);
    let effect = |fade: f64| TransitionPlan {
        style: TransitionStyle::EchoOut, effect_seconds: 3.0, effect_start_seconds: out.duration - 3.0,
        outgoing_hold_seconds: fade - 3.0, beat_seconds: 0.5, ..at_the_edges(&out, 0.0, fade)
    };
    assert!(allowed(&out, &inc, &effect(6.0)));
    assert!(!allowed(&out, &inc, &effect(9.0)));
}

/// The music under a voice is turned down, and further where it is loud and the
/// voice is not.
#[test]
fn the_music_under_the_words_is_turned_down() {
    use super::super::voices::lead;
    let shaped = |words: f64, music: f64| {
        let out = record(&[(120.0, 1.0, true), (30.0, words, true)]);
        let inc = record(&[(24.0, music, false), (120.0, 1.0, true)]);
        let mut plan = at_the_edges(&out, 0.0, 12.0);
        lead(&out, &inc, &mut plan, 0.0);
        assert!(plan.outgoing_hold_seconds > 5.0, "{plan:?}");
        plan.bed_gain_db
    };
    let (even, loud, soft) = (shaped(1.0, 1.0), shaped(0.5, 1.0), shaped(1.0, 0.4));
    assert!((even + 10.0).abs() < 1.0 && loud < even - 4.0 && soft > even + 2.0, "{even} {loud} {soft}");
    assert!([even, loud, soft].iter().all(|db| (-18.0..=-6.0).contains(db)));
}

/// Without the ear for voices, and without a lyric, a mix is not cut down to
/// nothing: one song goes, and the other comes.
#[test]
fn not_knowing_who_sings_makes_no_cut() {
    use super::super::voices::{careful, unknown, CAREFUL_SECONDS};
    let out = record(&[(16.0, 0.6, false), (184.0, 1.0, true)]);
    let deaf = Analysis { voice_from_lyric: false, ..out.clone() };
    let mut plan = at_the_edges(&out, 0.0, 8.0);
    assert!(!unknown(&out, &out, &plan));
    assert!(unknown(&deaf, &out, &plan) && unknown(&out, &deaf, &plan) && unknown(&out, &Analysis::default(), &plan));
    careful(&mut plan, out.duration);
    assert!(plan.one_after_the_other && plan.fade_seconds == CAREFUL_SECONDS);
}
