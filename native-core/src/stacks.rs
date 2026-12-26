//! What the app's threads are busy with, by name.
//!
//! How long each thread ran is easy to ask for; which functions it ran in is
//! not. For a moment every running thread is looked at many times a second and
//! the functions it is in are written down. Those found most often are those the
//! processor's time goes to. A thread is held still only while its registers and
//! the frames under them are read, which takes some microseconds, and nothing is
//! allocated meanwhile: the thread may hold the allocator's lock.

/// One place in the code and how often a thread was found there.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct HotSpotRec {
    /// The thread's name; "main" for the first one.
    pub thread: String,
    /// The app's own functions on the way there, the innermost first.
    pub path: Vec<String>,
    /// The function it was in, the system's or the app's.
    pub at: String,
    pub count: u32,
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct HotSpotsRec {
    /// How many times the threads were looked at.
    pub looks: u32,
    pub spots: Vec<HotSpotRec>,
}

/// Looks at the running threads `times` times, `every_ms` apart. With
/// `main_only` the first thread alone, running or not: where it is stuck.
/// Nothing on systems other than Apple's.
#[uniffi::export]
pub fn hot_spots(times: u32, every_ms: u32, main_only: bool) -> HotSpotsRec {
    #[cfg(all(target_vendor = "apple", target_arch = "aarch64"))]
    return apple::look(times.min(1_000), every_ms.max(5), main_only);
    #[cfg(not(all(target_vendor = "apple", target_arch = "aarch64")))]
    {
        let _ = (times, every_ms, main_only);
        HotSpotsRec { looks: 0, spots: Vec::new() }
    }
}

/// The frames of `return addresses` innermost first, told apart into where the
/// thread was and the app's own functions above it.
#[cfg_attr(not(all(target_vendor = "apple", target_arch = "aarch64")), allow(dead_code))]
fn told(frames: &[(String, bool)]) -> (String, Vec<String>) {
    let at = frames.first().map(|f| f.0.clone()).unwrap_or_default();
    let mut path: Vec<String> = Vec::new();
    for (name, own) in frames {
        if *own && path.last() != Some(name) { path.push(name.clone()) }
        if path.len() == 4 { break }
    }
    (at, path)
}

#[cfg(all(target_vendor = "apple", target_arch = "aarch64"))]
mod apple {
    use super::{told, HotSpotRec, HotSpotsRec};
    use std::collections::HashMap;
    use std::ffi::{c_char, c_int, c_void, CStr};

    type Port = u32;
    const DEEPEST: usize = 64;
    const BASIC_INFO: i32 = 3;
    const RUNNING: i32 = 1;
    const ARM_STATE_64: i32 = 6;
    /// Pointers signed by the system's own code carry the signature up here.
    const ADDRESS: u64 = 0x0000_007f_ffff_ffff;

    #[repr(C)]
    #[derive(Default)]
    struct BasicInfo {
        user: [i32; 2],
        system: [i32; 2],
        cpu_usage: i32,
        policy: i32,
        run_state: i32,
        flags: i32,
        suspend_count: i32,
        sleep_time: i32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct State {
        x: [u64; 29],
        fp: u64,
        lr: u64,
        sp: u64,
        pc: u64,
        cpsr: u32,
        pad: u32,
    }

    #[repr(C)]
    struct Found {
        file: *const c_char,
        base: *mut c_void,
        name: *const c_char,
        start: *mut c_void,
    }

    extern "C" {
        static mach_task_self_: Port;
        fn task_threads(task: Port, list: *mut *mut Port, count: *mut u32) -> c_int;
        fn thread_info(thread: Port, flavor: i32, out: *mut i32, count: *mut u32) -> c_int;
        fn thread_suspend(thread: Port) -> c_int;
        fn thread_resume(thread: Port) -> c_int;
        fn thread_get_state(thread: Port, flavor: i32, out: *mut u32, count: *mut u32) -> c_int;
        fn mach_port_deallocate(task: Port, name: Port) -> c_int;
        fn vm_deallocate(task: Port, address: usize, size: usize) -> c_int;
        fn vm_read_overwrite(task: Port, address: usize, size: usize, into: usize, read: *mut usize) -> c_int;
        fn pthread_self() -> *mut c_void;
        fn pthread_mach_thread_np(thread: *mut c_void) -> Port;
        fn pthread_from_mach_thread_np(thread: Port) -> *mut c_void;
        fn pthread_getname_np(thread: *mut c_void, name: *mut c_char, length: usize) -> c_int;
        fn dladdr(address: *const c_void, found: *mut Found) -> c_int;
        fn dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void;
        fn free(pointer: *mut c_void);
    }

    pub fn look(times: u32, every_ms: u32, main_only: bool) -> HotSpotsRec {
        // SAFETY: a port of this thread, only compared with.
        let me = unsafe { pthread_mach_thread_np(pthread_self()) };
        let mut names: HashMap<Port, Option<String>> = HashMap::new();
        let mut seen: HashMap<(Port, Vec<u64>), u32> = HashMap::new();
        for turn in 0..times {
            if turn > 0 { std::thread::sleep(std::time::Duration::from_millis(every_ms as u64)) }
            let (mut list, mut count) = (std::ptr::null_mut::<Port>(), 0u32);
            // SAFETY: the list is the system's, given back below with each port.
            unsafe {
                if task_threads(mach_task_self_, &mut list, &mut count) != 0 || list.is_null() { continue }
                for index in 0..count as usize {
                    let thread = *list.add(index);
                    let main = index == 0;
                    if thread != me && (main || !main_only) && (main_only || running(thread)) {
                        // Not the one that feeds the speaker: it has a deadline.
                        let named = names.entry(thread).or_insert_with(|| name(thread, main));
                        if named.is_some() {
                            let mut frames = [0u64; DEEPEST];
                            let depth = walk(thread, &mut frames);
                            if depth > 0 { *seen.entry((thread, frames[..depth].to_vec())).or_default() += 1 }
                        }
                    }
                    mach_port_deallocate(mach_task_self_, thread);
                }
                vm_deallocate(mach_task_self_, list as usize, count as usize * size_of::<Port>());
            }
        }

        let mut known: HashMap<u64, (String, bool)> = HashMap::new();
        let mut spots: HashMap<(String, Vec<String>, String), u32> = HashMap::new();
        for ((thread, frames), count) in seen {
            let named: Vec<(String, bool)> =
                frames.iter().map(|&at| known.entry(at).or_insert_with(|| function(at)).clone()).collect();
            let (at, path) = told(&named);
            let thread = names.get(&thread).cloned().flatten().unwrap_or_default();
            *spots.entry((thread, path, at)).or_default() += count;
        }
        let mut spots: Vec<HotSpotRec> = spots.into_iter()
            .map(|((thread, path, at), count)| HotSpotRec { thread, path, at, count })
            .collect();
        spots.sort_by(|a, b| b.count.cmp(&a.count));
        spots.truncate(60);
        HotSpotsRec { looks: times, spots }
    }

    unsafe fn running(thread: Port) -> bool {
        let mut info = BasicInfo::default();
        let mut count = (size_of::<BasicInfo>() / 4) as u32;
        thread_info(thread, BASIC_INFO, &mut info as *mut _ as *mut i32, &mut count) == 0 && info.run_state == RUNNING
    }

    /// None for a thread that is left alone.
    unsafe fn name(thread: Port, main: bool) -> Option<String> {
        if main { return Some("main".into()) }
        let own = pthread_from_mach_thread_np(thread);
        if own.is_null() { return None }
        let mut text = [0 as c_char; 64];
        pthread_getname_np(own, text.as_mut_ptr(), text.len());
        let name = CStr::from_ptr(text.as_ptr()).to_string_lossy().into_owned();
        let low = name.to_lowercase();
        if low.contains("remoteio") || low.contains("audio.io") || low.contains("caudio") { return None }
        Some(if name.is_empty() { "worker".into() } else { name })
    }

    /// The addresses the thread is in, innermost first, without allocating.
    unsafe fn walk(thread: Port, frames: &mut [u64; DEEPEST]) -> usize {
        if thread_suspend(thread) != 0 { return 0 }
        let mut state: State = std::mem::zeroed();
        let mut count = (size_of::<State>() / 4) as u32;
        let mut depth = 0;
        if thread_get_state(thread, ARM_STATE_64, &mut state as *mut _ as *mut u32, &mut count) == 0 {
            frames[0] = state.pc & ADDRESS;
            depth = 1;
            let mut at = state.fp & ADDRESS;
            // Each frame begins with where the one before it does, and the
            // address it goes back to.
            while depth < DEEPEST && at != 0 && at % 8 == 0 {
                let (mut pair, mut read) = ([0u64; 2], 0usize);
                if vm_read_overwrite(mach_task_self_, at as usize, 16, pair.as_mut_ptr() as usize, &mut read) != 0 { break }
                let (next, back) = (pair[0] & ADDRESS, pair[1] & ADDRESS);
                if back < 0x1000 { break }
                frames[depth] = back - 4;
                depth += 1;
                if next <= at { break }
                at = next;
            }
        }
        thread_resume(thread);
        depth
    }

    /// A function's name, and whether it is the app's.
    fn function(at: u64) -> (String, bool) {
        let mut found = Found {
            file: std::ptr::null(), base: std::ptr::null_mut(), name: std::ptr::null(), start: std::ptr::null_mut(),
        };
        // SAFETY: only looks the address up; the strings belong to the loader.
        unsafe {
            if dladdr(at as *const c_void, &mut found) == 0 || found.file.is_null() { return (format!("{at:#x}"), false) }
            let file = CStr::from_ptr(found.file).to_string_lossy();
            let image = file.rsplit('/').next().unwrap_or("").to_string();
            let own = file.contains(".app/");
            if found.name.is_null() {
                // To be looked up in the build's own symbols.
                return (format!("{image}+{:#x}", at - found.base as u64), own);
            }
            let name = readable(CStr::from_ptr(found.name));
            (if own { name } else { format!("{image}: {name}") }, own)
        }
    }

    /// Swift's names as they are written in the code, without the types.
    unsafe fn readable(name: &CStr) -> String {
        type Demangle = unsafe extern "C" fn(*const c_char, usize, *mut c_char, *mut usize, u32) -> *mut c_char;
        let plain = name.to_string_lossy().into_owned();
        if !plain.starts_with("$s") && !plain.starts_with("_$s") { return shortened(&plain) }
        let anywhere = -2isize as *mut c_void;
        let call = dlsym(anywhere, c"swift_demangle".as_ptr());
        if call.is_null() { return plain }
        let demangle: Demangle = std::mem::transmute(call);
        let made = demangle(name.as_ptr(), name.to_bytes().len(), std::ptr::null_mut(), std::ptr::null_mut(), 0);
        if made.is_null() { return plain }
        let text = CStr::from_ptr(made).to_string_lossy().into_owned();
        free(made as *mut c_void);
        shortened(&text)
    }

    fn shortened(name: &str) -> String {
        let short: String = name.chars().take(140).collect();
        short.replace("BitChord.", "")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_where_it_was_and_the_apps_own_way_there() {
        let frames = [("libsystem: memmove", false), ("Mixer.fill", true), ("Mixer.fill", true), ("SwiftUI: body", false),
                      ("LyricsPane.body", true), ("Root.body", true), ("App.main", true), ("start", true)]
            .map(|(name, own)| (name.to_string(), own));
        let (at, path) = told(&frames);
        assert_eq!(at, "libsystem: memmove");
        assert_eq!(path, ["Mixer.fill", "LyricsPane.body", "Root.body", "App.main"]);
        assert_eq!(told(&[]), (String::new(), Vec::new()));
    }

    #[test]
    #[cfg(not(target_vendor = "apple"))]
    fn elsewhere_it_says_nothing() {
        assert!(hot_spots(3, 5, false).spots.is_empty());
    }
}
