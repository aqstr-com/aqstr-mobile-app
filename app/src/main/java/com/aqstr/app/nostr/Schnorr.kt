package com.aqstr.app.nostr

import fr.acinq.secp256k1.Secp256k1

/** BIP-340 verification only: signing happens in the user's signer app, never in AQSTR */
object Schnorr {
    fun verify(event: NostrEvent): Boolean = runCatching {
        event.computeId() == event.id && Secp256k1.verifySchnorr(Hex.decode(event.sig), Hex.decode(event.id), Hex.decode(event.pubkey))
    }.getOrDefault(false)
}
