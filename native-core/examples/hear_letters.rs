//! What the word timing model hears in songs: `hear_letters <model> <letters.json: [index,…]> <out folder> <file.f32 at 16 kHz × 1.25>...`
fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let ear = native_core::ear::Ear::load(args[0].as_ref()).unwrap();
    let columns: Vec<Vec<u32>> = std::fs::read_to_string(&args[1]).unwrap().trim_matches(['[', ']', '\n']).split(',').map(|v| vec![v.trim().parse().unwrap()]).collect();
    let threads = std::env::var("T").ok().and_then(|t| t.parse().ok()).unwrap_or(4);
    let pool = std::sync::Arc::new(rten::ThreadPool::with_num_threads(threads));
    let (step, context) = (32 * 40, 110);
    for path in &args[3..] {
        let sound: Vec<f32> = std::fs::read(path).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect();
        let began = std::time::Instant::now();
        let whole = sound.len() / 320;
        let mut out: Vec<u8> = Vec::new();
        for first in (0..whole).step_by(step) {
            let mut window = vec![0f32; 480_080];
            for (i, v) in window.iter_mut().enumerate() {
                if let Some(s) = (first * 320 + i).checked_sub(context * 320).and_then(|at| sound.get(at)) { *v = *s }
            }
            let part = ear.hear(&window, &columns, context, step.min(whole - first), || rten::RunOptions::default().with_thread_pool(Some(pool.clone())), || false).unwrap().unwrap();
            out.extend(part.iter().flat_map(|v| v.to_le_bytes()));
        }
        let name = std::path::Path::new(path).file_stem().unwrap().to_string_lossy();
        std::fs::write(format!("{}/{name}.f32", args[2]), out).unwrap();
        println!("{:.1}s for {:.0}s of song  {name}", began.elapsed().as_secs_f64(), sound.len() as f64 / 12_800.0);
    }
}
