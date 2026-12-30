//! Prints the verdicts of both judges on pairs of files: `same_report a b [a b …]`.
fn main() {
    let files: Vec<String> = std::env::args().skip(1).collect();
    for pair in files.chunks_exact(2) {
        let t = std::time::Instant::now();
        let v = native_core::fingerprint::compare_files(&pair[0], &pair[1]);
        let took = t.elapsed().as_secs_f64();
        let t = std::time::Instant::now();
        let old = native_core::align::align_files(&pair[0], &pair[1]).map(|a| {
            let offsets = a.segments.iter().map(|s| s.offset);
            let spread = offsets.clone().fold(f64::MIN, f64::max) - offsets.fold(f64::MAX, f64::min);
            a.is_confident() && a.minimum_window_similarity - a.baseline >= 0.06 && spread <= 1.0
        });
        let v = v.unwrap_or(native_core::fingerprint::Verdict { same: false, offset: 0.0, distance: 9.0, worst: 9.0 });
        println!("{}\t{}\t{}\t{:.3}\t{:.3}\t{:.2}\t{:.2}\t{:?}\t{:.2}", pair[0], pair[1], v.same, v.distance, v.worst, v.offset, took, old, t.elapsed().as_secs_f64());
    }
}
