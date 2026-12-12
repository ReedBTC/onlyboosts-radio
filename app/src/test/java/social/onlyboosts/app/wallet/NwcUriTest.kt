package social.onlyboosts.app.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.nostr.hexToBytes

class NwcUriTest {
    private val wallet = "b889ff5b1513b641e2a139f661a661364979c5beee91842f8f0ef42ab558e9d4"
    private val secret = "71a8c14c1407c113601079c4302dab36460f0ccd0ad506f1f2dc73b5100e4f3c"

    @Test fun parsesTheNipExample() {
        val s = "nostr+walletconnect://$wallet?relay=wss%3A%2F%2Frelay.damus.io&secret=$secret"
        val u = NwcUri.parse(s)!!
        assertEquals(wallet, u.walletPubkeyHex)
        assertEquals(listOf("wss://relay.damus.io"), u.relays)
        assertEquals(secret, u.secretHex)
        assertNull(u.lud16)
        assertEquals(WalletKeys.xOnlyPubkeyHex(secret.hexToBytes()), u.clientPubkeyHex)
    }

    @Test fun acceptsTheOtherSpellingSeveralRelaysAndLud16() {
        val s = "nostrwalletconnect:$wallet?relay=wss://a.example/v1&relay=wss%3A%2F%2Fb.example&" +
            "relay=wss://a.example/v1&relay=https://nope.example&secret=${secret.uppercase()}&lud16=me%40example.com"
        val u = NwcUri.parse(s)!!
        assertEquals(listOf("wss://a.example/v1", "wss://b.example"), u.relays)
        assertEquals(secret, u.secretHex)
        assertEquals("me@example.com", u.lud16)
        assertNotNull(NwcUri.parse("  NOSTR+WALLETCONNECT://${wallet.uppercase()}/?relay=wss://r.example&secret=$secret\n"))
    }

    @Test fun refusesBadStrings() {
        val ok = "nostr+walletconnect://$wallet?relay=wss://r.example&secret=$secret"
        assertNotNull(NwcUri.parse(ok))
        assertNull(NwcUri.parse(""))
        assertNull(NwcUri.parse("https://$wallet?relay=wss://r.example&secret=$secret"))
        assertNull(NwcUri.parse("nostr+walletconnect://${wallet.dropLast(1)}?relay=wss://r.example&secret=$secret"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet?relay=wss://r.example"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet?relay=wss://r.example&secret=${secret.dropLast(2)}"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet?relay=wss://r.example&secret=${"0".repeat(64)}"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet?relay=ws://r.example&secret=$secret"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet?secret=$secret"))
        assertNull(NwcUri.parse("nostr+walletconnect://$wallet"))
    }

    @Test fun toStringHidesTheSecret() {
        val u = NwcUri.parse("nostr+walletconnect://$wallet?relay=wss://r.example&secret=$secret")!!
        assertFalse(u.toString().contains(secret))
        assertFalse(u.toString().contains(secret.take(16)))
    }
}
