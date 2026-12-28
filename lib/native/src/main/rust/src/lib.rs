use dummy;

use jni::objects::JClass;
use jni::sys::jint;
use jni::JNIEnv;

#[no_mangle]
pub extern "system" fn Java_io_github_sudiptokumar_functionkeyboard_libnative_TestKt_dummyAdd(
    _env: JNIEnv,
    _class: JClass,
    a: jint,
    b: jint,
) -> jint {
    dummy::addnumbers(a, b)
}

/// Keeps the vendored TinyASR C API linked into fl_native; the JNI
/// bridge in tinyasr_jni.c calls it. Returns the TinyASR API version.
#[no_mangle]
pub extern "C" fn fk_tinyasr_version() -> u32 {
    tinyasr::version()
}
