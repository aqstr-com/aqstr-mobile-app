package com.aqstr.app.nostr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors produced with nostr-tools (the library the AQSTR server verifies with) */
class NostrTest {
    private val pubHex = "7e7e9c42a91bfef19fa929e5fda1b72e0ebc1a4c1141673e2794234d86addf4e"
    private val npub = "npub10elfcs4fr0l0r8af98jlmgdh9c8tcxjvz9qkw038js35mp4dma8qzvjptg"

    private val signedJson = """{"kind":1,"created_at":1700000000,"tags":[["e","abc","wss://r.example/x"],["p","q\"uote"],["t","ünïcode 🎉"]],"content":"line1\nline2\t\"q\" \\ / </script> \u0007 é 🎉\r\b\f","pubkey":"7e7e9c42a91bfef19fa929e5fda1b72e0ebc1a4c1141673e2794234d86addf4e","id":"c504de012dbba40bdf47ff43484d0786a26e36cd3aa6166520c940be827156ff","sig":"2fddb0bbd2ab22fdd8540ea5f78a478752588c3e1145d6276c9dcc47bf08117a4a78b057a4d3164ce8aa096b848f97620163433c985053440ffc12c748ab98ba"}"""

    @Test fun npubRoundTrips() {
        assertEquals(pubHex, Nip19.parsePublicKey(npub))
        assertEquals(pubHex, Nip19.parsePublicKey(pubHex.uppercase()))
        assertEquals(npub, Nip19.npub(pubHex))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadChecksum() {
        Nip19.parsePublicKey(npub.dropLast(1) + "q")
    }

    @Test fun idMatchesNostrTools() {
        val event = NostrEvent.fromJson(JSONObject(signedJson), keepSigned = true)
        assertEquals(event.id, event.computeId())
        assertTrue(Schnorr.verify(event))
        // Round-trips through the JSON the page receives
        assertTrue(Schnorr.verify(NostrEvent.fromJson(event.toJson(), keepSigned = true)))
    }

    @Test fun tamperedEventFailsVerification() {
        val event = NostrEvent.fromJson(JSONObject(signedJson), keepSigned = true)
        assertFalse(Schnorr.verify(event.copy(content = event.content + "x")))
    }

    @Test fun wrongPubkeyFailsVerification() {
        val event = NostrEvent.fromJson(JSONObject(signedJson), keepSigned = true)
        val other = event.copy(pubkey = "0".repeat(63) + "1")
        assertFalse(Schnorr.verify(other.copy(id = other.computeId())))
    }
}
