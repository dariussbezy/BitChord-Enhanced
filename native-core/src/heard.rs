//! The clock of what is actually coming out of the speaker.
//!
//! The mixer works ahead of the listener twice over: it keeps a quarter of a
//! second queued, and the device holds each buffer for a while before it
//! sounds. Anything drawn against the music, such as a video's picture or a
//! lyric, has to follow the sound itself, so the mixer says where its rendered
//! audio ends, the device callback says when what it took will have been
//! heard, and a reader works back from the two.

use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, MutexGuard, OnceLock};
use std::time::{Duration, Instant};

/// A reading this far behind the last one is a jump nobody announced, not the
/// clock waiting for its sound, and is believed.
const MAX_WAIT_SECONDS: f64 = 2.5;

#[derive(Clone, Copy)]
struct Anchor {
    /// Song position just after the last frame in the ring.
    end: f64,
    /// Song seconds per second of output.
    rate: f64,
    sample_rate: f64,
    /// The clock never reads earlier than this: where the song last jumped to
    /// or was resumed from, then the latest position read since.
    floor: f64,
    /// Reads stay on `floor` until the mixer next says where it is.
    held: bool,
    /// Seeks asked for that the mixer has not got to. What it says until then
    /// is about the place being left.
    seeks: u32,
}

/// What a device says of its delay, listened to for a while before it is
/// believed.
///
/// Android's word for it comes from a clock of its own, which is wrong for the
/// first seconds of a stream and jumps about when the phone is busy. Taken as
/// it came, the words were ahead of the voice or behind it until that settled.
/// The delay itself hardly changes while music plays, so what is said over and
/// over is the truth, and the rest is not.
struct Settling {
    /// The readings of the last quarter of a second.
    readings: [u32; 64],
    count: usize,
    since: u64,
    /// When sound last started, and when it was last asked for.
    started: u64,
    last: u64,
    /// The middle reading of each of the last quarters.
    middles: [u32; 12],
    quarters: usize,
    /// What it settled on, and what is counted on the way there.
    target: u32,
    used: u32,
}

impl Settling {
    const QUARTER: u64 = 250_000;
    /// A stream's first word is not listened to at all.
    const WARMING: u64 = 1_000_000;
    /// Longer than this without a buffer, and the sound has started anew.
    const GAP: u64 = 500_000;
    /// Readings this close say the same.
    const ALIKE: u32 = 25_000;
    /// The furthest the words are moved in a quarter: too little to be seen.
    const STEP: u32 = 20_000;

    const fn new() -> Self {
        Self { readings: [0; 64], count: 0, since: 0, started: 0, last: 0, middles: [0; 12], quarters: 0, target: 0, used: 0 }
    }

    fn begin(&mut self, usual: u32) {
        (self.target, self.used) = (usual, usual);
        (self.count, self.quarters) = (0, 0);
    }

    /// Runs in the device callback: everything it needs is in place.
    fn hear(&mut self, now: u64, said: Option<u32>) -> u32 {
        if now.saturating_sub(self.last) > Self::GAP {
            (self.started, self.since) = (now, now);
            (self.count, self.quarters) = (0, 0);
        }
        self.last = now;
        if let Some(said) = said.filter(|_| now.saturating_sub(self.started) >= Self::WARMING && self.count < self.readings.len()) {
            self.readings[self.count] = said;
            self.count += 1;
        }
        if now.saturating_sub(self.since) >= Self::QUARTER {
            self.since = now;
            if self.count >= 3 {
                let readings = &mut self.readings[..self.count];
                readings.sort_unstable();
                self.middles[self.quarters % self.middles.len()] = readings[readings.len() / 2];
                self.quarters += 1;
            }
            self.count = 0;
            self.settle();
            self.used = if self.target > self.used { (self.used + Self::STEP).min(self.target) } else { self.used.saturating_sub(Self::STEP).max(self.target) };
        }
        self.used
    }

    fn settle(&mut self) {
        let count = self.quarters.min(self.middles.len());
        if count < 8 {
            return;
        }
        let mut sorted = self.middles;
        let sorted = &mut sorted[..count];
        sorted.sort_unstable();
        let middle = sorted[count / 2];
        let agree = sorted.iter().filter(|one| one.abs_diff(middle) <= Self::ALIKE).count();
        if agree * 4 >= count * 3 && middle.abs_diff(self.target) > 6_000 {
            self.target = middle;
        }
    }
}

pub struct HeardClock {
    /// Only where the device's word needs it: Android.
    settling: Option<Mutex<Settling>>,
    anchor: Mutex<Anchor>,
    /// When the last frame the device took will have been heard, in
    /// microseconds of `origin()`.
    heard_until: AtomicU64,
    /// The longest delay the present route can have, in microseconds, and what
    /// takes the place of a longer one. iOS has said two seconds of a Bluetooth
    /// headset, and the words then ran two seconds behind the song.
    longest_delay: AtomicU64,
    usual_delay: AtomicU64,
    /// What the device last said of its delay, and what was made of it.
    said_delay: AtomicU64,
    used_delay: AtomicU64,
}

fn origin() -> Instant {
    static ORIGIN: OnceLock<Instant> = OnceLock::new();
    *ORIGIN.get_or_init(Instant::now)
}

fn micros(at: Instant) -> u64 {
    at.saturating_duration_since(origin()).as_micros() as u64
}

impl HeardClock {
    pub fn new() -> Self {
        Self::with(cfg!(target_os = "android"))
    }

    fn with(settles: bool) -> Self {
        // Started here so the audio callback never has to.
        origin();
        Self {
            settling: settles.then(|| Mutex::new(Settling::new())),
            anchor: Mutex::new(Anchor { end: 0.0, rate: 1.0, sample_rate: 0.0, floor: 0.0, held: true, seeks: 0 }),
            heard_until: AtomicU64::new(0),
            longest_delay: AtomicU64::new(u64::MAX),
            usual_delay: AtomicU64::new(0),
            said_delay: AtomicU64::new(0),
            used_delay: AtomicU64::new(0),
        }
    }

    fn lock(&self) -> MutexGuard<'_, Anchor> {
        self.anchor.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// The mixer: the ring now ends at `end`.
    pub fn publish(&self, end: f64, rate: f64, sample_rate: u32) {
        let mut anchor = self.lock();
        if anchor.seeks > 0 {
            return;
        }
        anchor.end = end;
        anchor.rate = rate;
        anchor.sample_rate = sample_rate as f64;
        anchor.held = false;
    }

    /// The song jumped to `at`, or another song starts there: wait on it until
    /// its sound arrives.
    pub fn jump(&self, at: f64) {
        let mut anchor = self.lock();
        anchor.floor = at.max(0.0);
        anchor.held = true;
    }

    /// A seek to `at` was asked for; the mixer answers with `seek_done`.
    pub fn seek_asked(&self, at: f64) {
        self.jump(at);
        self.lock().seeks += 1;
    }

    pub fn seek_done(&self) {
        let mut anchor = self.lock();
        anchor.seeks = anchor.seeks.saturating_sub(1);
    }

    /// Playback is starting again from rest. The clock stays where it stopped
    /// until the device has really made a sound.
    pub fn resume(&self, buffered_frames: u64) {
        self.read(buffered_frames);
    }

    /// The device callback: it took `frames` of music, the first of which
    /// sounds after `delay`.
    pub fn took(&self, now: Instant, delay: Duration, frames: usize, sample_rate: u32) {
        self.said_delay.store(delay.as_micros() as u64, Ordering::Relaxed);
        let length = Duration::from_secs_f64(frames as f64 / sample_rate.max(1) as f64).as_micros() as u64;
        let now = micros(now);
        let Some(settling) = &self.settling else {
            let delay = self.believable(delay).as_micros() as u64;
            self.used_delay.store(delay, Ordering::Relaxed);
            self.heard_until.store(now + delay + length, Ordering::Release);
            return;
        };
        let said = self.known(delay).map(|delay| delay.as_micros().min(u32::MAX as u128) as u32);
        // Held only while the route is told: what was counted before stands.
        let delay = match settling.try_lock() {
            Ok(mut settling) => settling.hear(now, said) as u64,
            Err(_) => self.used_delay.load(Ordering::Relaxed),
        };
        self.used_delay.store(delay, Ordering::Relaxed);
        // Buffers are asked for in bursts and sound one after the other: each
        // follows the last, drawn slowly to where the delay puts it.
        let there = now + delay + length;
        let next = self.heard_until.load(Ordering::Relaxed) + length;
        let until = if next.abs_diff(there) > 100_000 { there } else { (next * 15 + there) / 16 };
        self.heard_until.store(until, Ordering::Release);
    }

    /// What the present route usually holds, and the longest it can. A longest
    /// of zero believes the device: a route such as AirPlay really holds seconds.
    pub fn set_route_delay(&self, usual: f64, longest: f64) {
        let micros = |seconds: f64| (seconds.max(0.0) * 1_000_000.0) as u64;
        let was = self.usual_delay.swap(micros(usual), Ordering::AcqRel);
        if let Some(settling) = self.settling.as_ref().filter(|_| was != micros(usual)) {
            settling.lock().unwrap_or_else(|poisoned| poisoned.into_inner()).begin(micros(usual) as u32);
        }
        self.longest_delay.store(if longest > 0.0 { micros(longest) } else { u64::MAX }, Ordering::Release);
    }

    /// Runs in the device callback: no waiting, no logging.
    fn believable(&self, delay: Duration) -> Duration {
        self.known(delay).unwrap_or_else(|| Duration::from_micros(self.usual_delay.load(Ordering::Acquire)))
    }

    /// No device sounds the moment it is given something: one that says so does
    /// not know, as Android's until it has played for a while.
    fn known(&self, delay: Duration) -> Option<Duration> {
        (delay >= Duration::from_millis(1) && delay.as_micros() as u64 <= self.longest_delay.load(Ordering::Acquire)).then_some(delay)
    }

    /// How long the device holds sound before it is heard, in seconds: by its
    /// own word, and as it is counted.
    pub fn delays(&self) -> (f64, f64) {
        let seconds = |cell: &AtomicU64| cell.load(Ordering::Relaxed) as f64 / 1_000_000.0;
        (seconds(&self.said_delay), seconds(&self.used_delay))
    }

    pub fn read(&self, buffered_frames: u64) -> f64 {
        self.read_at(buffered_frames, Instant::now())
    }

    /// Where the song is at the ring's far end, whatever the device still holds.
    /// None while it waits for a first sound.
    pub fn leaving_ring(&self, buffered_frames: u64) -> Option<f64> {
        let anchor = self.lock();
        if anchor.held || anchor.sample_rate <= 0.0 {
            return None;
        }
        Some((anchor.end - buffered_frames as f64 / anchor.sample_rate * anchor.rate).max(0.0))
    }

    fn read_at(&self, buffered_frames: u64, now: Instant) -> f64 {
        let mut anchor = self.lock();
        if anchor.held || anchor.sample_rate <= 0.0 {
            return anchor.floor;
        }
        let queued = buffered_frames as f64 / anchor.sample_rate;
        let in_device = self
            .heard_until
            .load(Ordering::Acquire)
            .saturating_sub(micros(now)) as f64
            / 1_000_000.0;
        let heard = (anchor.end - (queued + in_device) * anchor.rate).max(0.0);
        if heard > anchor.floor || anchor.floor - heard > MAX_WAIT_SECONDS {
            anchor.floor = heard;
        }
        anchor.floor
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: u32 = 48_000;
    const DELAY: Duration = Duration::from_millis(40);

    fn near(a: f64, b: f64) {
        assert!((a - b).abs() < 0.001, "{a} is not {b}");
    }

    #[test]
    fn the_queue_and_the_device_are_both_taken_off() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.publish(10.0, 1.0, RATE);
        clock.took(now, DELAY, 480, RATE);
        // 250 ms queued, 40 ms of device, 10 ms of buffer.
        near(clock.read_at(12_000, now), 9.70);
        near(clock.read_at(12_000, now + Duration::from_millis(5)), 9.705);
    }

    #[test]
    fn an_impossible_delay_is_believed_only_where_it_can_be_true() {
        let clock = HeardClock::new();
        let now = Instant::now();
        let long = Duration::from_millis(2_020);
        clock.publish(10.0, 1.0, RATE);
        // AirPlay, or a route nobody described.
        clock.took(now, long, 480, RATE);
        near(clock.read_at(12_000, now), 7.72);
        // A Bluetooth headset.
        clock.set_route_delay(0.18, 0.6);
        clock.took(now, long, 480, RATE);
        near(clock.read_at(12_000, now), 9.56);
        assert_eq!(clock.delays(), (2.02, 0.18));
        // What it says is used while it is possible.
        clock.took(now, Duration::from_millis(160), 480, RATE);
        near(clock.read_at(12_000, now), 9.58);
    }

    #[test]
    fn a_device_that_does_not_know_its_delay_has_the_usual_one() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.set_route_delay(0.1, 0.6);
        clock.publish(10.0, 1.0, RATE);
        clock.took(now, Duration::from_millis(210), 480, RATE);
        near(clock.read_at(12_000, now), 9.53);
        clock.took(now, Duration::from_micros(3), 480, RATE);
        near(clock.read_at(12_000, now), 9.64);
    }

    /// How far the clock is from what is heard, at worst, from `after` on, for a
    /// device that really holds 200 ms and says of it what `says` does.
    fn worst(usual: f64, after: f64, says: impl Fn(f64) -> f64, late: impl Fn(u64) -> u64) -> (f64, f64) {
        let clock = HeardClock::with(true);
        clock.set_route_delay(usual, 0.6);
        let start = Instant::now() + Duration::from_secs(1);
        let (mut ahead, mut behind) = (0f64, 0f64);
        // Twenty seconds of 10 ms buffers; a song that never leaves the ring dry.
        for n in 0..2_000u64 {
            let sounds = n * 10_000 + 200_000;
            let asked = n * 10_000 + late(n);
            let now = start + Duration::from_micros(asked);
            // The ring ends where the song has been mixed to, 250 ms on.
            clock.publish((n + 25) as f64 * 0.01, 1.0, RATE);
            // The device's own word is right about a burst when it is right at all.
            let own = (sounds.saturating_sub(asked)) as f64 / 1e6;
            let at = asked as f64 / 1e6;
            let said = says(at);
            clock.took(now, Duration::from_secs_f64((own + said).max(0.0)), 480, RATE);
            let queued = 24 * 480;
            let look = now + Duration::from_millis(3);
            let heard = clock.read_at(queued, look);
            let truth = at + 0.003 - 0.2;
            if at > after {
                ahead = ahead.max(heard - truth);
                behind = behind.max(truth - heard);
            }
        }
        (ahead, behind)
    }

    #[test]
    fn a_device_wrong_at_first_is_not_followed_there() {
        // Known from before: right from the start, whatever is said meanwhile.
        let (ahead, behind) = worst(0.2, 0.5, |at| if at < 1.8 { 0.25 } else { 0.0 }, |_| 0);
        assert!(ahead < 0.02 && behind < 0.02, "{ahead} {behind}");
        // Not known: there within a few seconds, and it stays.
        let (ahead, behind) = worst(0.1, 5.5, |_| 0.0, |_| 0);
        assert!(ahead < 0.02 && behind < 0.02, "{ahead} {behind}");
    }

    #[test]
    fn a_reading_that_jumps_about_moves_nothing() {
        let jumps = |at: f64| match (at * 100.0) as u64 % 37 { 0..=2 => 0.3, 3..=5 => -0.2, 6 => -5.0, other => (other % 5) as f64 * 0.004 - 0.008 };
        let (ahead, behind) = worst(0.2, 0.5, jumps, |_| 0);
        assert!(ahead < 0.03 && behind < 0.03, "{ahead} {behind}");
    }

    #[test]
    fn buffers_asked_for_in_bursts_sound_one_after_the_other() {
        // Four at a time, every 40 ms.
        let (ahead, behind) = worst(0.2, 0.5, |_| 0.0, |n| 30_000 - (n % 4) * 10_000);
        assert!(ahead < 0.045 && behind < 0.045, "{ahead} {behind}");
    }

    #[test]
    fn what_left_the_ring_is_counted_on_between_two_fillings() {
        let clock = HeardClock::new();
        assert_eq!(clock.leaving_ring(0), None);
        clock.publish(10.0, 1.0, RATE);
        near(clock.leaving_ring(12_000).unwrap(), 9.75);
        near(clock.leaving_ring(6_000).unwrap(), 9.875);
        clock.jump(3.0);
        assert_eq!(clock.leaving_ring(6_000), None);
    }

    #[test]
    fn speed_scales_what_is_still_to_come() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.publish(10.0, 2.0, RATE);
        clock.took(now, DELAY, 480, RATE);
        near(clock.read_at(12_000, now), 9.40);
    }

    #[test]
    fn a_resume_waits_for_the_sound() {
        let clock = HeardClock::new();
        let start = Instant::now();
        clock.publish(10.0, 1.0, RATE);
        clock.took(start, DELAY, 480, RATE);
        // Long paused: the device has played out what it had.
        let later = start + Duration::from_secs(5);
        near(clock.read_at(12_000, later), 9.75);
        // Still nothing taken: it does not run on.
        near(clock.read_at(12_000, later + Duration::from_millis(300)), 9.75);
        // The first buffer is taken, but not yet heard.
        let first = later + Duration::from_millis(400);
        clock.took(first, DELAY, 480, RATE);
        near(clock.read_at(11_520, first), 9.75);
        near(clock.read_at(11_520, first + DELAY), 9.75);
        near(clock.read_at(11_520, first + DELAY + Duration::from_millis(10)), 9.76);
    }

    #[test]
    fn a_new_song_waits_behind_the_one_still_queued() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.publish(200.0, 1.0, RATE);
        clock.took(now, Duration::ZERO, 0, RATE);
        near(clock.read_at(12_000, now), 199.75);
        clock.jump(30.0);
        near(clock.read_at(12_000, now), 30.0);
        // 100 ms of it rendered behind 150 ms of the old song.
        clock.publish(30.1, 1.0, RATE);
        near(clock.read_at(12_000, now), 30.0);
        clock.publish(30.3, 1.0, RATE);
        near(clock.read_at(12_000, now), 30.05);
    }

    #[test]
    fn a_seek_is_followed_from_the_moment_it_is_asked_for() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.publish(100.0, 1.0, RATE);
        clock.seek_asked(40.0);
        // The mixer has not got to it yet.
        clock.publish(100.01, 1.0, RATE);
        near(clock.read_at(0, now), 40.0);
        clock.seek_done();
        clock.publish(40.2, 1.0, RATE);
        near(clock.read_at(4_800, now), 40.1);
    }

    #[test]
    fn a_seek_back_is_followed() {
        let clock = HeardClock::new();
        let now = Instant::now();
        clock.publish(100.0, 1.0, RATE);
        near(clock.read_at(0, now), 100.0);
        clock.jump(99.0);
        clock.publish(99.0, 1.0, RATE);
        near(clock.read_at(0, now), 99.0);
        // Even one nobody announced.
        clock.publish(20.0, 1.0, RATE);
        near(clock.read_at(0, now), 20.0);
    }
}
