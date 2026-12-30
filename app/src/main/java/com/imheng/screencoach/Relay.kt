package com.imheng.screencoach

/** Where the user's own relay is. See the folder "relay" in this project. */
object Relay {
    /** Empty until the relay exists. Replaced only by the on-device test. */
    @Volatile internal var address: String = BuildConfig.RELAY

    val exists get() = address.isNotEmpty()

    fun forPhone(key: String) = "${if (address.startsWith("127.0.0.1")) "ws" else "wss"}://$address/phone/$key"

    /** What the user pastes into Claude once. Whoever has it can use this phone, so it stays on the phone. */
    fun forClaude(key: String) = "https://$address/mcp/$key"
}
