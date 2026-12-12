package social.onlyboosts.app.wallet

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import social.onlyboosts.app.nostr.NostrEvent

class NwcClientTest {
    private val wallet = FakeWallet()
    private val transport = FakeTransport(wallet)
    private val secret = "71a8c14c1407c113601079c4302dab36460f0ccd0ad506f1f2dc73b5100e4f3c"
    private val uri = NwcUri.parse(
        "nostr+walletconnect://${wallet.pubkeyHex}?relay=wss://r1.example&relay=wss://r2.example&secret=$secret",
    )!!
    private val client = NwcClient(uri, transport, now = { 1_700_000_000 })
    private val preimage = "ab".repeat(32)

    private fun nip44Wallet() {
        transport.info = wallet.infoEvent("pay_invoice pay_keysend get_balance get_info lookup_invoice", "nip44_v2 nip04")
    }

    private fun ok(method: String, result: String) = """{"result_type":"$method","error":null,"result":$result}"""

    @Test fun payInvoiceReturnsThePreimage() = runBlocking {
        nip44Wallet()
        wallet.answer = { ok("pay_invoice", """{"preimage":"$preimage","fees_paid":1000}""") }
        val r = client.payInvoice("lnbc10n1fake")
        assertEquals(preimage, r.preimage)

        val req = wallet.received.single()
        assertEquals("pay_invoice", req.method)
        assertEquals("lnbc10n1fake", req.params["invoice"]!!.jsonPrimitive.content)
        val ev = req.event
        assertEquals(23194, ev.kind)
        assertEquals(uri.clientPubkeyHex, ev.pubkey)
        assertTrue(ev.verify())
        assertTrue(listOf("p", wallet.pubkeyHex) in ev.tags)
        assertTrue(listOf("encryption", "nip44_v2") in ev.tags)
        // As the site's library: no expiration tag.
        assertTrue(ev.tags.none { it[0] == "expiration" })
        assertFalse(ev.content.contains("lnbc"))
    }

    @Test fun theReplySubscriptionOpensBeforeThePublish() = runBlocking {
        nip44Wallet()
        wallet.answer = { ok("pay_invoice", """{"preimage":"$preimage"}""") }
        client.payInvoice("lnbc1")
        // The fake delivers only to subscriptions already open, so a reply at all also proves the order.
        assertEquals(listOf("sub:13194", "sub:23195", "pub:23194"), transport.log)
    }

    @Test fun walletErrorKeepsItsCode() = runBlocking {
        nip44Wallet()
        for (code in listOf("FAILURE_REASON_NO_ROUTE", "INSUFFICIENT_BALANCE", "NOT_IMPLEMENTED", "RESTRICTED", "NOT_FOUND")) {
            wallet.answer = { """{"result_type":"pay_invoice","error":{"code":"$code","message":"nope"},"result":null}""" }
            try {
                client.payInvoice("lnbc1")
                fail("no exception for $code")
            } catch (e: NwcWalletException) {
                assertEquals(code, e.code)
                assertEquals("nope", e.walletMessage)
                assertTrue(e.message!!.startsWith(code))
            }
        }
    }

    @Test fun noReplyIsATimeoutNotAFailure() = runBlocking {
        nip44Wallet()
        wallet.answer = { null }
        try {
            client.payInvoice("lnbc1", timeoutMs = 300)
            fail()
        } catch (e: NwcReplyTimeoutException) {
            assertEquals("pay_invoice", e.method)
        }
        Unit
    }

    @Test fun lookupReturnsAKeysendRecordWithoutAnInvoice() = runBlocking {
        nip44Wallet()
        wallet.answer = {
            ok("lookup_invoice", """{"type":"outgoing","invoice":"","payment_hash":"${"cd".repeat(32)}",""" +
                """"preimage":"$preimage","amount":21000,"settled_at":1700000001}""")
        }
        val r = client.lookupInvoice("cd".repeat(32))
        assertEquals("", r["invoice"]!!.jsonPrimitive.content)
        assertEquals(21000L, r["amount"]!!.jsonPrimitive.long)
        assertEquals("cd".repeat(32), wallet.received.single().params["payment_hash"]!!.jsonPrimitive.content)

        // And one with no invoice field at all.
        wallet.answer = { ok("lookup_invoice", """{"type":"outgoing","preimage":"$preimage"}""") }
        assertEquals(preimage, client.lookupInvoice("cd".repeat(32))["preimage"]!!.jsonPrimitive.content)
    }

    @Test fun keysendSendsTlvRecordsInTheNipShape() = runBlocking {
        nip44Wallet()
        wallet.answer = { ok("pay_keysend", """{"preimage":"$preimage"}""") }
        val r = client.payKeysend(21_000, "02" + "11".repeat(32), preimage,
            listOf(NwcClient.Tlv(7629169, "7b7d"), NwcClient.Tlv(696969, "6f6e6c79")))
        assertEquals(preimage, r.preimage)
        val p = wallet.received.single().params
        assertEquals(21000L, p["amount"]!!.jsonPrimitive.long)
        assertEquals("02" + "11".repeat(32), p["pubkey"]!!.jsonPrimitive.content)
        assertEquals(preimage, p["preimage"]!!.jsonPrimitive.content)
        val tlv = p["tlv_records"]!!.jsonArray.map { it.jsonObject }
        assertEquals(7629169L, tlv[0]["type"]!!.jsonPrimitive.long)
        assertEquals("7b7d", tlv[0]["value"]!!.jsonPrimitive.content)
        assertEquals(696969L, tlv[1]["type"]!!.jsonPrimitive.long)
    }

    @Test fun usesNip44OnlyWhenTheInfoEventListsIt() = runBlocking {
        // An info event with no encryption tag: NIP-04, no encryption tag on the request.
        transport.info = wallet.infoEvent("pay_invoice get_balance", null)
        wallet.answer = { ok("get_balance", """{"balance":123000}""") }
        assertEquals(123000L, client.getBalance())
        assertFalse(wallet.received.last().nip44)
        assertTrue(wallet.received.last().event.tags.none { it[0] == "encryption" })
        assertTrue(Nip04.looksLikeNip04(wallet.received.last().event.content))
        assertEquals(listOf("pay_invoice", "get_balance"), client.serviceInfo()!!.capabilities)
        assertEquals(listOf("nip04"), client.serviceInfo()!!.encryptions)

        // A fresh client for a nip44 wallet.
        val t2 = FakeTransport(wallet).apply { info = wallet.infoEvent("get_balance", "nip04 nip44_v2") }
        val c2 = NwcClient(uri, t2)
        assertEquals(123000L, c2.getBalance())
        assertTrue(wallet.received.last().nip44)
    }

    @Test fun noInfoEventMeansNip04() = runBlocking {
        transport.info = null
        wallet.answer = { ok("get_balance", """{"balance":5}""") }
        assertEquals(5L, client.getBalance())
        assertFalse(wallet.received.last().nip44)
        assertNull(client.serviceInfo())
    }

    @Test fun aLegacyVersionTagMeansNip44() = runBlocking {
        transport.info = wallet.infoEvent("pay_invoice|pay_keysend,get_balance", null)
            .let { WalletKeys.sign(wallet.secretHex, 1000, NwcClient.KIND_INFO, listOf(listOf("v", "1.0")), it.content) }
        val info = client.serviceInfo()!!
        assertEquals(listOf("pay_invoice", "pay_keysend", "get_balance"), info.capabilities)
        assertEquals(listOf("nip04", "nip44_v2"), info.encryptions)
        wallet.answer = { ok("get_balance", """{"balance":1}""") }
        client.getBalance()
        assertTrue(wallet.received.last().nip44)
    }

    @Test fun aDownRelayDoesNotCutTheInfoReadShort() = runBlocking {
        transport.deadRelays = setOf("wss://r1.example")
        transport.infoHangs = true
        val late = launch {
            delay(150)
            transport.deliverInfo(wallet.infoEvent("pay_keysend", "nip44_v2"))
        }
        val info = client.serviceInfo(timeoutMs = 2_000)
        late.join()
        assertEquals(listOf("pay_keysend"), info!!.capabilities)
        assertEquals(listOf("nip44_v2"), info.encryptions)
    }

    @Test fun aDefiniteNoInfoEventIsCachedADroppedRelayIsNot() = runBlocking {
        // r1 down, r2 answers "none": not definite, read again next time.
        transport.deadRelays = setOf("wss://r1.example")
        assertNull(client.serviceInfo())
        assertNull(client.serviceInfo())
        assertEquals(2, transport.log.count { it == "sub:13194" })
        // Both answer "none": definite, cached; requests go out as NIP-04 without another read.
        transport.deadRelays = emptySet()
        assertNull(client.serviceInfo())
        assertNull(client.serviceInfo())
        wallet.answer = { ok("get_balance", """{"balance":1}""") }
        client.getBalance()
        assertEquals(3, transport.log.count { it == "sub:13194" })
        assertFalse(wallet.received.last().nip44)
    }

    @Test fun serviceInfoIsCachedButATimeoutIsNot() = runBlocking {
        transport.infoHangs = true
        assertNull(client.serviceInfo(timeoutMs = 200))
        assertNull(client.serviceInfo(timeoutMs = 200))
        assertEquals(2, transport.log.count { it == "sub:13194" })

        transport.infoHangs = false
        nip44Wallet()
        val info = client.serviceInfo()!!
        assertTrue("pay_keysend" in info.capabilities)
        assertEquals(listOf("nip44_v2", "nip04"), info.encryptions)
        client.serviceInfo()
        wallet.answer = { ok("get_balance", """{"balance":1}""") }
        client.getBalance()
        assertEquals(3, transport.log.count { it == "sub:13194" })
        assertTrue(wallet.received.last().nip44)
    }

    @Test fun aForgedInfoEventIsIgnored() = runBlocking {
        val impostor = FakeWallet("00000000000000000000000000000000000000000000000000000000000000b2")
        val forged = impostor.infoEvent("pay_invoice", "nip44_v2").copy(pubkey = wallet.pubkeyHex)
        transport.info = forged
        assertNull(client.serviceInfo())
    }

    @Test fun forgedRepliesAreIgnored() = runBlocking {
        nip44Wallet()
        val impostor = FakeWallet("00000000000000000000000000000000000000000000000000000000000000b2")
        val fakePre = "ee".repeat(32)
        wallet.forgeries = { r, real ->
            val body = ok("pay_invoice", """{"preimage":"$fakePre"}""")
            listOf(
                // Another key, signed properly: the wrong author (the filter would drop it; the client must too).
                impostor.reply(r.event, body, nip44 = true),
                // Claims the wallet's pubkey, signed by another key: a bad signature.
                impostor.reply(r.event, body, nip44 = true).copy(pubkey = wallet.pubkeyHex),
                // The real reply with its content swapped: id and signature no longer match.
                real.copy(content = wallet.reply(r.event, body, nip44 = true).content),
                // Properly signed by the wallet but answering a different request.
                wallet.reply(r.event.copy(id = "00".repeat(32)), body, nip44 = true),
            )
        }
        wallet.answer = { ok("pay_invoice", """{"preimage":"$preimage"}""") }
        // Deliver the forgeries straight to the listener, bypassing the fake relay filter.
        val direct = object : NwcTransport by transport {
            override suspend fun publish(relays: List<String>, event: NostrEvent): Int {
                val out = wallet.handle(event)
                for (ev in out) transport.deliverUnfiltered(ev)
                return relays.size
            }
        }
        val c = NwcClient(uri, direct)
        assertEquals(preimage, c.payInvoice("lnbc1").preimage)

        // Forgeries alone: nothing is accepted, the call times out.
        wallet.answer = { null }
        wallet.forgeries = { _, _ -> emptyList() }
        val onlyForged = object : NwcTransport by transport {
            override suspend fun publish(relays: List<String>, event: NostrEvent): Int {
                wallet.handle(event)
                val body = ok("pay_invoice", """{"preimage":"$fakePre"}""")
                transport.deliverUnfiltered(impostor.reply(event, body, nip44 = true).copy(pubkey = wallet.pubkeyHex))
                transport.deliverUnfiltered(impostor.reply(event, body, nip44 = true))
                return relays.size
            }
        }
        try {
            NwcClient(uri, onlyForged).payInvoice("lnbc1", timeoutMs = 300)
            fail()
        } catch (e: NwcReplyTimeoutException) {
            // expected
        }
        Unit
    }

    @Test fun aReplyWithNeitherResultNorErrorIsIgnored() = runBlocking {
        nip44Wallet()
        wallet.answer = { """{"result_type":"pay_invoice"}""" }
        try {
            client.payInvoice("lnbc1", timeoutMs = 300)
            fail()
        } catch (e: NwcReplyTimeoutException) {
            // ambiguous, never a failure
        }
        Unit
    }

    @Test fun transportFailuresBeforeSendingAreTransportExceptions() = runBlocking {
        nip44Wallet()
        client.serviceInfo()
        transport.failSubscribe = true
        try {
            client.payInvoice("lnbc1"); fail()
        } catch (e: NwcTransportException) {
            // expected
        }
        transport.failSubscribe = false
        transport.failPublish = true
        try {
            client.payInvoice("lnbc1"); fail()
        } catch (e: NwcTransportException) {
            // expected
        }
        assertTrue(wallet.received.isEmpty())
    }

    @Test fun getInfoReadsAliasAndMethods() = runBlocking {
        nip44Wallet()
        wallet.answer = { ok("get_info", """{"alias":"Hub","methods":["pay_invoice","get_balance"],"network":"mainnet"}""") }
        val info = client.getInfo()
        assertEquals("Hub", info.alias)
        assertEquals(listOf("pay_invoice", "get_balance"), info.methods)
        assertEquals(listOf("nip44_v2", "nip04"), info.encryptions)
        assertTrue(wallet.received.single().params == JsonObject(emptyMap()))
    }

    @Test fun closeClosesTheTransport() {
        client.close()
        assertTrue(transport.closed)
    }
}
