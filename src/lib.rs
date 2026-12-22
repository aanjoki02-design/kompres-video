#[path = "rustsrc/main.rs"]
mod core;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

#[no_mangle]
pub extern "system" fn Java_com_panda_compressor_RustCompression_nativeBuildArguments(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
    output: JString,
    preset: JString,
) -> jstring {
    let input: String = env
        .get_string(&input)
        .map(|value| value.into())
        .unwrap_or_default();
    let output: String = env
        .get_string(&output)
        .map(|value| value.into())
        .unwrap_or_default();
    let preset: String = env
        .get_string(&preset)
        .map(|value| value.into())
        .unwrap_or_default();

    let arguments = core::build_ffmpeg_arguments(&input, &output, &preset);
    env.new_string(arguments)
        .map(|value| value.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
