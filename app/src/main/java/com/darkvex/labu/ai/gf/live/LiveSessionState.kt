package com.darkvex.labu.ai.gf.live

enum class LiveSessionState(val wireName: String) {
    DISCONNECTED("disconnected"),
    CONNECTING("connecting"),
    LISTENING("listening"),
    PROCESSING("processing"),
    SPEAKING("speaking"),
    INTERRUPTED("interrupted"),
    ERROR("error")
}
