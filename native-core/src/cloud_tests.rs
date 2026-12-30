use super::*;
use std::io::{Read, Write};
use std::sync::{Arc, Mutex};

struct Asked { head: String, body: Vec<u8> }
impl Asked {
    fn path(&self) -> &str { self.head.split(' ').nth(1).unwrap_or("") }
    fn json(&self) -> Value { serde_json::from_slice(&self.body).unwrap() }
    fn text(&self) -> String { String::from_utf8_lossy(&self.body).into_owned() }
}
type Seen = Arc<Mutex<Vec<Asked>>>;

/// A service on this machine that answers as `answers` says, and what it was asked.
fn service(answers: impl Fn(&Asked, usize) -> (u16, String) + Send + Sync + 'static) -> (String, Seen) {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let seen: Seen = Default::default();
    let (all, answers) = (seen.clone(), Arc::new(answers));
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let (all, answers) = (all.clone(), answers.clone());
            std::thread::spawn(move || {
                let mut stream = stream.unwrap();
                let (mut data, mut buffer) = (Vec::new(), vec![0u8; 65536]);
                loop {
                    let end = loop {
                        if let Some(at) = data.windows(4).position(|w| w == b"\r\n\r\n") { break at }
                        let n = stream.read(&mut buffer).unwrap_or(0);
                        if n == 0 { return }
                        data.extend_from_slice(&buffer[..n]);
                    };
                    let head = String::from_utf8_lossy(&data[..end]).to_lowercase();
                    let long: usize = head.lines().find_map(|l| l.strip_prefix("content-length: ")).and_then(|v| v.parse().ok()).unwrap_or(0);
                    while data.len() < end + 4 + long {
                        let n = stream.read(&mut buffer).unwrap_or(0);
                        if n == 0 { return }
                        data.extend_from_slice(&buffer[..n]);
                    }
                    let asked = Asked { head: String::from_utf8_lossy(&data[..end]).into_owned(), body: data[end + 4..end + 4 + long].to_vec() };
                    data.drain(..end + 4 + long);
                    let (status, answer) = { let mut all = all.lock().unwrap(); let n = all.len(); let answer = answers(&asked, n); all.push(asked); answer };
                    let extra = if status == 429 { "retry-after: 0\r\n" } else { "" };
                    let _ = write!(stream, "HTTP/1.1 {status} X\r\ncontent-length: {}\r\n{extra}\r\n{answer}", answer.len());
                }
            });
        }
    });
    (base, seen)
}

/// Seconds of a tone that rests for half a second at every fifth.
fn sound(seconds: usize) -> Vec<i16> {
    (0..seconds * RATE).map(|i| {
        let t = i as f64 / RATE as f64;
        if t % 5.0 > 4.5 { 0 } else { ((t * 2200.0).sin() * 9000.0 + (i * 7919 % 1601) as f64) as i16 }
    }).collect()
}

fn of(kind: AiKind) -> AiService { AiService { kind, key: "secret-key-1234".into() } }
fn write(base: String, hears: AiKind, reads: Option<AiKind>, sound: &[i16]) -> Result<Vec<WrittenLine>, AiError> {
    let stop = AtomicBool::new(false);
    let song = Named { title: "Lumini", artist: "Ană" };
    Caller { stop: &stop, base: Some(base) }.write(&of(hears), reads.map(of).as_ref(), &song, sound, |_, _| {})
}
fn texts(lines: &[WrittenLine]) -> Vec<&str> { lines.iter().map(|l| l.text.as_str()).collect() }

#[test]
fn flac_comes_out_as_it_went_in() {
    for long in [RATE * 9 + 123, 4096, 3, 1] {
        let mut sound = sound(10);
        sound.truncate(long);
        if long > 6 { sound[5] = i16::MIN; sound[6] = i16::MAX }
        let packed = flac(&sound);
        let path = std::env::temp_dir().join(format!("bitchord-flac-{}-{long}.flac", std::process::id()));
        std::fs::write(&path, &packed).unwrap();
        let back = sound_of(path.to_str().unwrap(), 60.0, &HashMap::new(), &AtomicBool::new(false));
        let _ = std::fs::remove_file(&path);
        let back = back.unwrap();
        assert_eq!(back.len(), sound.len());
        assert!(back.iter().zip(&sound).all(|(a, b)| (i32::from(*a) - i32::from(*b)).abs() <= 1), "{long}");
        if long > 100_000 { assert!(packed.len() < sound.len() * 2, "{} of {}", packed.len(), sound.len() * 2) }
    }
}

#[test]
fn gemini_hears_and_then_listens_again() {
    let (base, seen) = service(|asked, _| (200, if asked.path().contains("transcribe") {
        json!({ "candidates": [{ "content": { "parts": [{ "audioTranscription": { "text": "x", "words": [
            { "word": "Te", "endOffset": "0.300s" }, { "word": "vreau", "startOffset": "0.300s", "endOffset": "0.700s" },
            { "word": "lângă", "startOffset": "0.8s", "endOffset": "1.2s" }, { "word": "vine", "startOffset": "1.2s", "endOffset": "1.900s" },
            { "word": "Noapte", "startOffset": "4s", "endOffset": "4.5s" }, { "word": "bună", "startOffset": "4.5s", "endOffset": "5s" },
        ] } }] } }] }).to_string()
    } else {
        let said = json!({ "changes": [{ "line": 1, "text": "Te vreau lângă mine" }],
            "missing": [{ "start": 8.0, "end": 10.0, "text": "Rămâi aici" }, { "start": 4.4, "end": 5.0, "text": "noapte bună" }, { "start": 99, "end": 101, "text": "nu" }] });
        json!({ "candidates": [{ "content": { "parts": [{ "text": "hm", "thought": true }, { "text": said.to_string() }] } }] }).to_string()
    }));
    let lines = write(base, AiKind::Gemini, Some(AiKind::Gemini), &sound(12)).unwrap();
    assert_eq!(texts(&lines), ["Te vreau lângă mine", "Noapte bună", "Rămâi aici"]);
    assert_eq!((lines[0].start_ms, lines[0].end_ms, lines[1].start_ms, lines[2].start_ms), (0, 1900, 4000, 8000));
    let seen = seen.lock().unwrap();
    assert_eq!(seen.len(), 2);
    assert!(seen.iter().all(|a| a.head.to_lowercase().contains("x-goog-api-key: secret-key-1234") && !a.path().contains("secret")));
    let first = seen[0].json();
    assert_eq!(first["generationConfig"]["audioTranscriptionConfig"]["wordTimestamp"], true);
    assert!(first["contents"][0]["parts"][0]["inlineData"]["data"].as_str().unwrap().starts_with("ZkxhQ"));
    let second = seen[1].json();
    let asked = second["contents"][0]["parts"][1]["text"].as_str().unwrap();
    assert!(asked.contains("Title: Lumini") && asked.contains("1 [0.0-1.9] Te vreau lângă vine"), "{asked}");
}

#[test]
fn what_transcription_leaves_empty_the_listener_writes_whole() {
    let (base, _) = service(|asked, _| if asked.path().contains("transcribe") { (404, r#"{"error":{"message":"gone"}}"#.into()) } else {
        let said = json!({ "changes": [], "missing": [{ "start": 1, "end": 3, "text": "One line" }] });
        (200, json!({ "candidates": [{ "content": { "parts": [{ "text": said.to_string() }] } }] }).to_string())
    });
    assert_eq!(texts(&write(base, AiKind::Gemini, Some(AiKind::Gemini), &sound(12)).unwrap()), ["One line"]);
}

fn whisper() -> String {
    json!({ "text": "", "segments": [
        { "start": 1.0, "end": 3.0, "text": " The whole glass does to", "avg_logprob": -0.3, "no_speech_prob": 0.1 },
        { "start": 5.0, "end": 7.0, "text": " Thank you for watching", "avg_logprob": -0.3, "no_speech_prob": 0.1 },
        { "start": 8.0, "end": 9.0, "text": " so", "avg_logprob": -1.4, "no_speech_prob": 0.9 },
        { "start": 9.0, "end": 11.0, "text": " Well it's gonna be the future soon", "avg_logprob": -0.2, "no_speech_prob": 0.0 },
    ] }).to_string()
}

#[test]
fn groq_hears_and_claude_reads() {
    let (base, seen) = service(|asked, _| (200, if asked.path().contains("transcriptions") { whisper() } else {
        json!({ "stop_reason": "end_turn", "content": [{ "type": "thinking", "thinking": "" }, { "type": "text",
            "text": json!({ "changes": [{ "line": 1, "text": "The whole class does too" }, { "line": 7, "text": "no" }], "missing": [{ "start": 1, "end": 2, "text": "made up" }] }).to_string() }] }).to_string()
    }));
    let lines = write(base, AiKind::Groq, Some(AiKind::Claude), &sound(12)).unwrap();
    assert_eq!(texts(&lines), ["The whole class does too", "Well it's gonna be the future soon"]);
    let seen = seen.lock().unwrap();
    assert!(seen[0].head.to_lowercase().contains("authorization: bearer secret-key-1234"));
    assert!(seen[0].head.contains("multipart/form-data; boundary=") && seen[0].text().contains("whisper-large-v3\r\n") && seen[0].text().contains("fLaC"));
    let body = seen[1].json();
    assert_eq!((body["model"].as_str(), body["fallbacks"].as_str()), (Some("claude-opus-5-6"), Some("default")));
    assert!(body.get("thinking").is_none() && body["output_config"]["format"]["schema"]["additionalProperties"] == false);
    let head = seen[1].head.to_lowercase();
    assert!(head.contains("x-api-key: secret-key-1234") && head.contains("anthropic-version: ") && head.contains("anthropic-beta: server-side-fallback"));
}

#[test]
fn chatgpt_gets_the_song_in_pieces_and_says_when() {
    let (base, seen) = service(|asked, n| (200, if asked.path().contains("transcriptions") {
        json!({ "text": format!("Line {n} is sung. And again") }).to_string()
    } else {
        json!({ "output": [{ "type": "reasoning" }, { "type": "message", "content": [{ "type": "output_text", "text": "{\"changes\":[],\"missing\":[]}" }] }] }).to_string()
    }));
    let lines = write(base, AiKind::OpenAi, Some(AiKind::OpenAi), &sound(40)).unwrap();
    let seen = seen.lock().unwrap();
    let heard = seen.iter().filter(|a| a.path().contains("transcriptions")).count();
    assert!((3..=6).contains(&heard), "{heard}");
    assert_eq!(lines.len(), heard * 2);
    assert!(lines.windows(2).all(|w| w[0].start_ms < w[1].start_ms) && lines.last().unwrap().end_ms <= 40_000);
    let body = seen.last().unwrap().json();
    assert_eq!((body["store"].as_bool(), body["text"]["format"]["strict"].as_bool()), (Some(false), Some(true)));
}

#[test]
fn a_song_is_parted_where_it_rests() {
    let sound = sound(40);
    let parts = pieces(&sound, 7, 16);
    assert_eq!((parts[0].0, parts.last().unwrap().1), (0, sound.len()));
    assert!(parts.windows(2).all(|w| w[0].1 == w[1].0 && (w[0].1 as f64 / RATE as f64) % 5.0 > 4.4));
    assert!(pieces(&[], 7, 16).is_empty());
}

#[test]
fn what_goes_wrong_is_told_apart() {
    let google = r#"{"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"#;
    let one = |status: u16, body: &'static str| {
        let (base, seen) = service(move |_, _| (status, body.into()));
        let wrong = write(base, AiKind::Gemini, None, &sound(3)).unwrap_err();
        let times = seen.lock().unwrap().len();
        (wrong, times)
    };
    assert_eq!(one(400, google), (AiError::Key, 1));
    assert_eq!(one(401, "{}"), (AiError::Key, 1));
    assert_eq!(one(429, r#"{"error":{"message":"insufficient_quota for secret-key-1234"}}"#), (AiError::Limit { why: "insufficient_quota for …".into() }, 1));
    assert_eq!(one(429, r#"{"error":{"message":"slow down"}}"#), (AiError::Limit { why: "slow down".into() }, 2));
    assert_eq!(one(400, r#"{"error":{"message":"too long"}}"#), (AiError::Failed { why: "too long".into() }, 1));
    assert_eq!(write("http://127.0.0.1:9".into(), AiKind::Groq, None, &sound(3)), Err(AiError::Unreachable));
    let mut bad = of(AiKind::Groq);
    bad.key = "a\nb".into();
    assert_eq!(Caller { stop: &AtomicBool::new(false), base: Some("http://127.0.0.1:9".into()) }.try_key(&bad), Err(AiError::Key));
}

#[test]
fn busy_once_or_a_model_gone_is_no_reason_to_give_up() {
    let (base, seen) = service(|asked, n| match n {
        0 => (429, "{}".into()),
        _ if asked.text().contains("whisper-large-v3\r\n") => (404, r#"{"error":{"message":"no such model"}}"#.into()),
        _ => (200, whisper()),
    });
    assert_eq!(write(base, AiKind::Groq, None, &sound(3)).unwrap().len(), 2);
    assert!(seen.lock().unwrap().last().unwrap().text().contains("whisper-large-v3-turbo"));
}

#[test]
fn a_model_with_too_much_to_do_leaves_it_to_the_next() {
    for busy in [(503, r#"{"error":{"message":"high demand"}}"#), (429, r#"{"error":{"message":"You exceeded your current quota, please check your plan and billing details."}}"#)] {
        let (base, seen) = service(move |asked, _| if asked.path().contains("transcribe") || asked.path().contains("3.8") { (busy.0, busy.1.into()) } else {
            let said = json!({ "changes": [], "missing": [{ "start": 1, "end": 3, "text": "and I wait (wait)" }] });
            (200, json!({ "candidates": [{ "content": { "parts": [{ "text": said.to_string() }] } }] }).to_string())
        });
        assert_eq!(texts(&write(base, AiKind::Gemini, Some(AiKind::Gemini), &sound(12)).unwrap()), ["And I wait (Wait)"]);
        assert!(seen.lock().unwrap().last().unwrap().path().contains("gemini-3.6-flash"));
    }
    let (base, _) = service(|_, _| (429, r#"{"error":{"message":"quota, billing"}}"#.into()));
    assert_eq!(write(base, AiKind::Gemini, None, &sound(3)), Err(AiError::Limit { why: "quota, billing".into() }));
}

#[test]
fn a_reader_that_fails_costs_nothing_that_was_heard() {
    for answer in [(200, r#"{"stop_reason":"refusal","content":[]}"#), (401, "{}"), (200, r#"{"stop_reason":"end_turn","content":[{"text":"sorry"}]}"#)] {
        let (base, _) = service(move |asked, _| if asked.path().contains("transcriptions") { (200, whisper()) } else { (answer.0, answer.1.into()) });
        assert_eq!(write(base, AiKind::Groq, Some(AiKind::Claude), &sound(3)).unwrap().len(), 2);
    }
}

#[test]
fn a_reader_may_not_rewrite_the_song() {
    let lines: Vec<_> = (0..9).map(|i| WrittenLine { start_ms: i * 1000, end_ms: i * 1000 + 900, text: format!("line number {i}") }).collect();
    let none: Vec<_> = (1..=9).map(|n| json!({ "line": n, "text": "" })).collect();
    assert_eq!(put_right(&lines, &json!({ "changes": none }), None), None);
    let joined = json!({ "changes": [{ "line": 1, "text": "line number one and then the next one with it too here" }, { "line": 2, "text": "" }, { "line": 0, "text": "x" }] });
    let out = put_right(&lines, &joined, None).unwrap();
    assert_eq!((out.len(), out[0].text.as_str()), (8, "line number 0"));
}

#[test]
fn words_make_lines_where_the_singer_breathes() {
    let words: Vec<Word> = "I wanna get lost at any cost, as long as I can find my way again".split(' ').enumerate()
        .map(|(i, w)| Word { start: i as f64 * 0.3, end: i as f64 * 0.3 + 0.3, text: w.into() }).collect();
    assert_eq!(texts(&lines_of(&words)), ["I wanna get lost at any cost,", "as long as I can find my way again"]);
}

#[test]
fn base64_is_filled_up() {
    assert_eq!([base64(b"M"), base64(b"Ma"), base64(b"Man")], ["TQ==", "TWE=", "TWFu"]);
}
