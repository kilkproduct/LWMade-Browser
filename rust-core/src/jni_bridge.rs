//! JNI bridge: the entire Kotlin/Rust surface of LWMade Browser.
//!
//! Kotlin counterpart: `com.lwmade.browser.privacy.RustFilterEngine`.
//! Keep the two in sync; the function list below is the complete contract
//! (see docs/adr/0003-jni-boundary.md). Handles are opaque `jlong` pointers
//! to a boxed `FilterEngine`. The Kotlin side serialises all calls on one
//! lock, and every entry point here is panic-guarded so a Rust panic can
//! never unwind across the FFI boundary into the JVM.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

use jni::objects::{JObject, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;

use crate::engine::FilterEngine;
use crate::rule::{ResourceType, RuleCategory};

fn run<T>(f: impl FnOnce() -> T, default: T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(default)
}

fn engine_mut<'a>(handle: jlong) -> Option<&'a mut FilterEngine> {
    if handle == 0 {
        None
    } else {
        Some(unsafe { &mut *(handle as *mut FilterEngine) })
    }
}

fn engine_ref<'a>(handle: jlong) -> Option<&'a FilterEngine> {
    if handle == 0 {
        None
    } else {
        Some(unsafe { &*(handle as *const FilterEngine) })
    }
}

fn return_string(env: &JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

/// `nativeCreate(): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeCreate(
    _env: JNIEnv,
    _this: JObject,
) -> jlong {
    run(|| Box::into_raw(Box::new(FilterEngine::new())) as jlong, 0)
}

/// `nativeDestroy(handle: Long)`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeDestroy(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) {
    if handle != 0 {
        let _ = catch_unwind(AssertUnwindSafe(|| unsafe {
            drop(Box::from_raw(handle as *mut FilterEngine));
        }));
    }
}

/// `nativeLoadRules(handle: Long, text: String, category: Int): String`
/// Returns `loaded=<n>;exceptions=<n>;cosmetic=<n>;unsupported=<n>;invalid=<n>`.
/// `category` is a `RuleCategory` code (0 ads, 1 trackers, 2 other).
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeLoadRules(
    mut env: JNIEnv,
    _this: JObject,
    handle: jlong,
    text: JString,
    category: jint,
) -> jstring {
    let text = match env.get_string(&text) {
        Ok(s) => String::from(s),
        Err(_) => String::new(),
    };
    let summary = run(
        || match engine_mut(handle) {
            Some(engine) => {
                let s = engine.load_filter_list_classified(&text, RuleCategory::from_code(category));
                format!(
                    "loaded={};exceptions={};cosmetic={};unsupported={};invalid={}",
                    s.network_rules, s.exception_rules, s.cosmetic_rules, s.unsupported_rules, s.invalid_lines
                )
            }
            None => String::new(),
        },
        String::new(),
    );
    return_string(&env, &summary)
}

/// `nativeCheck(handle: Long, url: String, sourceUrl: String, requestType: Int): Int`
/// Returns 0 = allow, 1 = block, 2 = exception (allow; counted separately).
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeCheck(
    mut env: JNIEnv,
    _this: JObject,
    handle: jlong,
    url: JString,
    source_url: JString,
    request_type: jint,
) -> jint {
    let url = match env.get_string(&url) {
        Ok(s) => String::from(s),
        Err(_) => String::new(),
    };
    let source_url = match env.get_string(&source_url) {
        Ok(s) => String::from(s),
        Err(_) => String::new(),
    };
    let rt = ResourceType::from_code(request_type);
    run(
        || match engine_ref(handle) {
            Some(engine) => engine.check(&url, &source_url, rt) as jint,
            None => 0,
        },
        0,
    )
}

/// `nativeRuleCount(handle: Long): Int` — blocking + exception rules.
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeRuleCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jint {
    run(|| engine_ref(handle).map_or(0, |e| e.rule_count() as jint), 0)
}

/// `nativeCheckedCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeCheckedCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().checked as jlong), 0)
}

/// `nativeBlockedCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeBlockedCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().blocked as jlong), 0)
}

/// `nativeBlockedAdsCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeBlockedAdsCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().blocked_ads as jlong), 0)
}

/// `nativeBlockedTrackersCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeBlockedTrackersCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().blocked_trackers as jlong), 0)
}

/// `nativeBlockedOtherCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeBlockedOtherCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().blocked_other as jlong), 0)
}

/// `nativeExceptionCount(handle: Long): Long`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeExceptionCount(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) -> jlong {
    run(|| engine_ref(handle).map_or(0, |e| e.stats().exceptions as jlong), 0)
}

/// `nativeResetStats(handle: Long)`
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeResetStats(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) {
    let _ = run(
        || {
            if let Some(engine) = engine_ref(handle) {
                engine.reset_stats();
            }
        },
        (),
    );
}

/// `nativeClear(handle: Long)` — removes all rules (statistics are kept).
#[no_mangle]
pub extern "system" fn Java_com_lwmade_browser_privacy_RustFilterEngine_nativeClear(
    _env: JNIEnv,
    _this: JObject,
    handle: jlong,
) {
    let _ = run(
        || {
            if let Some(engine) = engine_mut(handle) {
                engine.clear();
            }
        },
        (),
    );
}
