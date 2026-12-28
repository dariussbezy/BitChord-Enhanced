//! Writes the words of a song: `write_lyrics <encoder> <decoder> <languages,> <file.f32 16 kHz mono>...`
fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let writer = native_core::writer::Writer::load(args[0].as_ref(), args[1].as_ref()).unwrap();
    let own: Vec<String> = args[2].split(',').filter(|l| !l.is_empty()).map(String::from).collect();
    for path in &args[3..] {
        let sound: Vec<f32> = std::fs::read(path).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect();
        let began = std::time::Instant::now();
        let lines = writer.write(sound.len() as f64 / 16_000.0, 0.0, &own, |from, long| {
            let at = (from * 16_000.0) as usize;
            Some(sound[at.min(sound.len())..(at + (long * 16_000.0) as usize).min(sound.len())].to_vec())
        }, |_, _| true).unwrap();
        println!("# {path} {:.1}s", began.elapsed().as_secs_f64());
        for line in lines { println!("{}\t{}\t{}", line.start_ms, line.end_ms, line.text) }
    }
}
