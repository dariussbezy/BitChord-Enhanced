//! What the Android app asks of this crate: one call with a name and a JSON
//! body, answered in JSON. It plays through the system there, so all it needs
//! are the plans for Automix and the lyrics.

use std::sync::{Arc, Mutex, OnceLock};

use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JByteArray, JClass, JString};
use jni::EnvUnowned;
use serde::Deserialize;

use crate::analyzer::plan::facts;
use crate::writer::SongWriter;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Write {
    encoder: String,
    decoder: String,
    /// A file with all of the song in it.
    source: String,
    seconds: f64,
    #[serde(default)]
    from: f64,
    #[serde(default)]
    languages: Vec<String>,
}

/// One song is written at a time.
fn writing() -> &'static Mutex<Option<Arc<SongWriter>>> {
    static WRITING: OnceLock<Mutex<Option<Arc<SongWriter>>>> = OnceLock::new();
    WRITING.get_or_init(Default::default)
}

fn current() -> Option<Arc<SongWriter>> { writing().lock().unwrap_or_else(|p| p.into_inner()).clone() }

fn lines(of: &[crate::writer::WrittenLineRec]) -> serde_json::Value {
    of.iter().map(|l| serde_json::json!({ "start": l.start_ms, "end": l.end_ms, "text": l.text })).collect()
}

fn answer(name: &str, body: &[u8]) -> Result<Vec<u8>, String> {
    let read = |e: serde_json::Error| format!("{name}: {e}");
    let value = match name {
        "plan" => {
            let request: facts::Request = serde_json::from_slice(body).map_err(read)?;
            return serde_json::to_vec(&facts::plan_given(&request)).map_err(read);
        }
        "write" => {
            let ask: Write = serde_json::from_slice(body).map_err(read)?;
            let writer = SongWriter::new();
            *writing().lock().unwrap_or_else(|p| p.into_inner()) = Some(writer.clone());
            let written = writer.write(
                ask.encoder, ask.decoder, ask.source, Default::default(), ask.seconds, ask.from, ask.languages,
            );
            let mut current = writing().lock().unwrap_or_else(|p| p.into_inner());
            if current.as_ref().is_some_and(|now| Arc::ptr_eq(now, &writer)) { *current = None }
            lines(&written.map_err(|e| e.to_string())?)
        }
        "writing" => match current() {
            Some(writer) => serde_json::json!({ "progress": writer.progress(), "lines": lines(&writer.so_far()) }),
            None => serde_json::Value::Null,
        },
        "stopWriting" => {
            if let Some(writer) = current() { writer.stop() }
            serde_json::Value::Null
        }
        _ => return Err(format!("no such call: {name}")),
    };
    serde_json::to_vec(&value).map_err(read)
}

#[derive(Debug)]
enum Failed {
    Jni(jni::errors::Error),
    Refused(String),
}

impl From<jni::errors::Error> for Failed {
    fn from(e: jni::errors::Error) -> Self { Self::Jni(e) }
}

impl std::fmt::Display for Failed {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Jni(e) => e.fmt(f),
            Self::Refused(why) => f.write_str(why),
        }
    }
}

impl std::error::Error for Failed {}

/// `NativeCore.call(name, body)`. A refusal or a panic becomes an exception.
#[no_mangle]
pub extern "system" fn Java_com_music_bitchord_enhanced_NativeCore_call<'a>(
    mut env: EnvUnowned<'a>, _class: JClass<'a>, name: JString<'a>, body: JByteArray<'a>,
) -> JByteArray<'a> {
    env.with_env(|env| -> Result<JByteArray<'a>, Failed> {
        let name = name.try_to_string(env)?;
        let body = env.convert_byte_array(&body)?;
        Ok(env.byte_array_from_slice(&answer(&name, &body).map_err(Failed::Refused)?)?)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}
