package com.imheng.screencoach

/** The user's own relay, which connects this phone with Claude. See the folder "relay" in this project. */
class Relay(val address: String) {
    fun forPhone(key: String) = "${if (address.startsWith("127.0.0.1:")) "ws" else "wss"}://$address/phone/$key"

    /** What the user pastes into Claude once. Whoever has it can see this phone, so it stays on the phone. */
    fun forClaude(key: String) = "https://$address/mcp/$key"

    companion object {
        /** Creates the relay in the user's own free account, from this project. */
        const val CREATE = "https://deploy.workers.cloudflare.com/?url=https://github.com/imheng06/imheng/tree/main/relay"

        private val ADDRESS = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,}")

        /** From screencoach://relay/<address>, which the relay's own page opens. Null for anything else. */
        fun addressIn(link: String?) = link?.removePrefix("screencoach://relay/")?.takeIf { link != it && ADDRESS.matches(it) }
    }
}
