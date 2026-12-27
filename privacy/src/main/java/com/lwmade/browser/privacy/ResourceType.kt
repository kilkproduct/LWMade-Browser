package com.lwmade.browser.privacy

/**
 * Request/resource categories understood by the filter engine.
 *
 * [code] is the JNI contract with `rust-core/src/rule.rs`
 * (`ResourceType::from_code`); the two switch tables must stay in sync.
 */
enum class ResourceType(val code: Int) {
    DOCUMENT(0),
    STYLESHEET(1),
    IMAGE(2),
    MEDIA(3),
    FONT(4),
    SCRIPT(5),
    OBJECT(6),
    XML_HTTP_REQUEST(7),
    PING(8),
    WEBSOCKET(9),
    SUBDOCUMENT(10),
    OTHER(11);

    companion object {
        fun fromCode(code: Int): ResourceType = entries.firstOrNull { it.code == code } ?: OTHER
    }
}
