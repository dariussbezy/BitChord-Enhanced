//! What Android has to hand this library before it can open a sound output: the
//! Java machine and the app's context, which the output's driver asks about the
//! device through. Everything else goes through the bindings.

use jni::objects::{JClass, JObject};
use jni::EnvUnowned;

/// `com.bitchord.nativecore.Android.start(context)`, once, before the first call.
#[no_mangle]
pub extern "system" fn Java_com_bitchord_nativecore_Android_start<'a>(
    mut env: EnvUnowned<'a>, _class: JClass<'a>, context: JObject<'a>,
) {
    static STARTED: std::sync::Once = std::sync::Once::new();
    env.with_env(|env| -> Result<(), jni::errors::Error> {
        let vm = env.get_java_vm()?.get_raw();
        // Kept for as long as the process lives, as the driver expects.
        let context = env.new_global_ref(context)?.into_raw();
        STARTED.call_once(|| {
            // SAFETY: both are valid until the process ends: there is one
            // machine, and the reference is global and never given back.
            unsafe { ndk_context::initialize_android_context(vm.cast(), context.cast()) };
        });
        Ok(())
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}
