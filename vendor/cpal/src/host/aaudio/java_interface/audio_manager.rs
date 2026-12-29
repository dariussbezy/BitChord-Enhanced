// Changed for BitChord Enhanced: the property is read from the system itself.
// Asking android.os.SystemProperties through Java, as cpal 0.18.2 does, can
// panic inside the jni crate, and took a stream down that was open already.
use super::AudioManager;

impl AudioManager {
    /// Get the AAudio mixer burst count from system property
    pub fn get_mixer_bursts() -> Result<i32, String> {
        let mut value = [0; libc::PROP_VALUE_MAX as usize];
        // SAFETY: the name ends in a zero, and there is room for the longest value.
        let length = unsafe {
            libc::__system_property_get(c"aaudio.mixer_bursts".as_ptr(), value.as_mut_ptr())
        };
        if length <= 0 {
            return Ok(2);
        }
        // SAFETY: what was written ends in a zero.
        unsafe { std::ffi::CStr::from_ptr(value.as_ptr()) }
            .to_string_lossy()
            .trim()
            .parse::<i32>()
            .map_err(|error| error.to_string())
    }
}
