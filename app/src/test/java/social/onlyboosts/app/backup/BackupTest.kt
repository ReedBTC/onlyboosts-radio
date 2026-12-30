package social.onlyboosts.app.backup

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.backup.BackupMerge.Remote
import social.onlyboosts.app.backup.BackupMerge.Side
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.favorites.FavoritesWriterTest.Key
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationSource
import social.onlyboosts.app.radio.Stations
import java.util.Base64
import java.util.UUID
import kotlin.random.Random

/**
 * The backup of stations and pins (Reed, 2026-12-21). The merge's rules, then whole backups against relays held in
 * memory with a throwaway key and a stand-in codec (reversible, not encryption). Nothing is published anywhere.
 */
class BackupTest {

    private fun st(id: String, name: String = id, added: Long = 10, edited: Long = added, pinned: Boolean = false) =
        Station(id, name, listOf(StationSource(StationSource.Kind.CHART, range = "1y")), pinned = pinned, addedAt = added, editedAt = edited)

    private fun pin(guid: String, at: Long, title: String = guid) = Pin(social.onlyboosts.app.data.Pins.PLAYLIST, guid, title, at = at)

    private fun side(stations: List<Station> = emptyList(), gone: Map<String, Long> = emptyMap(), pins: List<Pin> = emptyList(), unpinned: Map<String, Long> = emptyMap()) =
        Side(stations, gone, pins, unpinned)

    private fun remote(stations: List<Station>, gone: Map<String, Long> = emptyMap(), pins: List<Pin> = emptyList(), unpinned: Map<String, Long> = emptyMap(), docs: Map<String, StationDoc>? = null) =
        Remote(ListDoc(stations.map { ListEntry(it.id, it.addedAt) }, gone, pins, unpinned), docs ?: stations.associate { it.id to StationDoc(station = it) })

    private val now = 1_000_000L

    // The merge.

    @Test fun aNewPhoneTakesTheAccountsStationsAndOffersNothingOfItsOwn() {
        val radio = Stations.stock()
        val m = BackupMerge.merge(side(listOf(radio)), remote(listOf(st("a"), st("b"))), now)
        assertEquals(listOf("a", "b"), m.side.stations.map { it.id })
        assertEquals(listOf("a", "b"), m.list.stations.map { it.id })
    }

    @Test fun anUntouchedRadioNeverOverwritesTheAccountsRadio() {
        val tuned = Stations.stock().copy(name = "My Radio", addedAt = 0, editedAt = 50)
        val m = BackupMerge.merge(side(listOf(Stations.stock())), remote(listOf(tuned)), now)
        assertEquals("My Radio", m.side.stations.single().name)
    }

    @Test fun anAccountWithNoBackupTakesEverythingThePhoneHas() {
        val m = BackupMerge.merge(side(listOf(Stations.stock(), st("a"))), Remote(null, emptyMap()), now)
        assertEquals(listOf(Station.RADIO_ID, "a"), m.list.stations.map { it.id })
    }

    @Test fun aStationIsNeverLostByBeingAbsent() {
        // The other phone's list never heard of "mine": it is kept, and the list gains it.
        val m = BackupMerge.merge(side(listOf(st("mine"))), remote(listOf(st("a"))), now)
        assertEquals(listOf("a", "mine"), m.list.stations.map { it.id })
        assertTrue(BackupMerge.dropsNothing(remote(listOf(st("a"))).list, m.list))
    }

    @Test fun aDeleteOnOnePhoneDeletesOnTheOtherAndALaterAddBringsItBack() {
        val gone = BackupMerge.merge(side(listOf(st("a", added = 50))), remote(emptyList(), gone = mapOf("a" to 100)), now)
        assertTrue(gone.side.stations.isEmpty())
        assertEquals(100L, gone.side.gone["a"])
        val back = BackupMerge.merge(side(listOf(st("a", added = 200))), remote(emptyList(), gone = mapOf("a" to 100)), now)
        assertEquals(listOf("a"), back.side.stations.map { it.id })
    }

    @Test fun aStationsOwnTombstoneWinsWhenTheListMissedTheDelete() {
        val r = Remote(ListDoc(listOf(ListEntry("a", 10))), mapOf("a" to StationDoc(goneAt = 90)))
        assertTrue(BackupMerge.merge(side(listOf(st("a", added = 10))), r, now).side.stations.isEmpty())
    }

    @Test fun theNewestChangeToAStationWinsEitherWay() {
        val mine = st("a", "Mine", added = 10, edited = 300)
        val theirs = st("a", "Theirs", added = 10, edited = 200)
        assertEquals("Mine", BackupMerge.merge(side(listOf(mine)), remote(listOf(theirs)), now).side.stations.single().name)
        val newer = st("a", "Newer", added = 10, edited = 400)
        assertEquals("Newer", BackupMerge.merge(side(listOf(mine)), remote(listOf(newer)), now).side.stations.single().name)
    }

    @Test fun aStationWhoseNoteHasNotComeStaysOnTheList() {
        val r = Remote(ListDoc(listOf(ListEntry("a", 10), ListEntry("b", 10))), mapOf("a" to StationDoc(station = st("a"))))
        val m = BackupMerge.merge(side(), r, now)
        assertEquals(listOf("a", "b"), m.list.stations.map { it.id })
        assertEquals(listOf("a"), m.side.stations.map { it.id })
    }

    // The order (Reed, 2026-12-22: Home is reordered by hand). The newer order wins, whole; without one, the account's.

    @Test fun aReorderOnThePhoneSurvivesTheNextSync() {
        val a = st("a"); val b = st("b"); val c = st("c")
        val local = Side(listOf(c, a, b), emptyMap(), emptyList(), emptyMap(), stationsOrderedAt = 500)
        val m = BackupMerge.merge(local, remote(listOf(a, b, c)), now)
        assertEquals(listOf("c", "a", "b"), m.side.stations.map { it.id })
        assertEquals(listOf("c", "a", "b"), m.list.stations.map { it.id })
        assertEquals(500L, m.list.stationsOrderedAt)
        assertEquals(500L, m.side.stationsOrderedAt)
    }

    @Test fun aNewerOrderFromAnotherPhoneWins() {
        val a = st("a"); val b = st("b"); val c = st("c")
        val local = Side(listOf(c, a, b), emptyMap(), emptyList(), emptyMap(), stationsOrderedAt = 500)
        val r = remote(listOf(b, a, c)).let { it.copy(list = it.list!!.copy(stationsOrderedAt = 600)) }
        val m = BackupMerge.merge(local, r, now)
        assertEquals(listOf("b", "a", "c"), m.side.stations.map { it.id })
        assertEquals(600L, m.list.stationsOrderedAt)
    }

    @Test fun aReorderKeepsAStationAddedElsewhereAndOneUntouchedHere() {
        // The radio untouched here still takes the place the listener dragged it to; one made on another phone follows.
        val radio = Stations.stock(); val a = st("a"); val d = st("d", added = 40)
        val local = Side(listOf(a, radio), emptyMap(), emptyList(), emptyMap(), stationsOrderedAt = 500)
        val m = BackupMerge.merge(local, remote(listOf(radio, a, d)), now)
        assertEquals(listOf("a", radio.id, "d"), m.side.stations.map { it.id })
    }

    @Test fun pinsKeepTheirOwnOrderTheSameWay() {
        val local = Side(emptyList(), emptyMap(), listOf(pin("y", 20), pin("x", 10)), emptyMap(), pinsOrderedAt = 300)
        val m = BackupMerge.merge(local, remote(emptyList(), pins = listOf(pin("x", 10), pin("y", 20))), now)
        assertEquals(listOf("y", "x"), m.side.pins.map { it.guid })
        assertEquals(300L, m.list.pinsOrderedAt)
        val older = BackupMerge.merge(local.copy(pinsOrderedAt = 0), remote(emptyList(), pins = listOf(pin("x", 10), pin("y", 20))), now)
        assertEquals(listOf("x", "y"), older.side.pins.map { it.guid })
    }

    @Test fun aReorderAloneIsAChangeToWrite() {
        val a = ListDoc(listOf(ListEntry("a", 1), ListEntry("b", 1)))
        assertFalse(BackupMerge.sameList(a, a.copy(stationsOrderedAt = 5)))
        assertFalse(BackupMerge.sameList(a, a.copy(pinsOrderedAt = 5)))
    }

    @Test fun theNewerBoostMessageWinsEitherWay() {
        // Reed, 2026-12-22: the default boost message follows the account; the newer edit wins, whole.
        val account = Remote(ListDoc(boostMessage = "From the account", boostMessageAt = 20), emptyMap())
        val newerHere = BackupMerge.merge(side().copy(boostMessage = "From this phone", boostMessageAt = 30), account, now)
        assertEquals("From this phone", newerHere.side.boostMessage)
        assertEquals("From this phone" to 30L, newerHere.list.boostMessage to newerHere.list.boostMessageAt)
        val olderHere = BackupMerge.merge(side().copy(boostMessage = "From this phone", boostMessageAt = 10), account, now)
        assertEquals("From the account" to 20L, olderHere.side.boostMessage to olderHere.side.boostMessageAt)
        // Cleared on another phone later: cleared here too.
        val cleared = BackupMerge.merge(side().copy(boostMessage = "Old", boostMessageAt = 10), Remote(ListDoc(boostMessage = "", boostMessageAt = 40), emptyMap()), now)
        assertEquals("" to 40L, cleared.side.boostMessage to cleared.side.boostMessageAt)
        // Never set anywhere: nothing.
        assertEquals("" to 0L, BackupMerge.merge(side(), Remote(null, emptyMap()), now).side.let { it.boostMessage to it.boostMessageAt })
        // A new message alone is a change to write.
        val a = ListDoc(listOf(ListEntry("a", 1)))
        assertFalse(BackupMerge.sameList(a, a.copy(boostMessage = "Hi", boostMessageAt = 5)))
    }

    @Test fun theNewerAutoBoostSettingsWinEitherWay() {
        // Reed, 2026-12-29: auto boost's settings ride the backup like the default boost message, the newer change whole.
        val account = Remote(ListDoc(autoBoost = AutoBoostDoc(on = true, sats = 21, limit = 2_100, at = 20)), emptyMap())
        val mine = AutoBoostDoc(on = false, sats = 50, limit = 5_000, at = 30)
        val newerHere = BackupMerge.merge(side().copy(autoBoost = mine), account, now)
        assertEquals(mine, newerHere.side.autoBoost)
        assertEquals(mine, newerHere.list.autoBoost)
        val olderHere = BackupMerge.merge(side().copy(autoBoost = mine.copy(at = 10)), account, now)
        assertEquals(account.list!!.autoBoost, olderHere.side.autoBoost)
        // Never changed anywhere: nothing, and the list stays as it was written before.
        assertEquals(null, BackupMerge.merge(side(), Remote(null, emptyMap()), now).list.autoBoost)
        assertEquals(BackupMerge.fingerprint(side()), BackupMerge.fingerprint(side().copy(autoBoost = null)))
        assertFalse(BackupMerge.fingerprint(side()) == BackupMerge.fingerprint(side().copy(autoBoost = mine)))
        // A change alone is a change to write.
        val a = ListDoc(listOf(ListEntry("a", 1)))
        assertFalse(BackupMerge.sameList(a, a.copy(autoBoost = mine)))
        // A version before this one reads the list without it.
        val text = """{"stations":[{"id":"a","addedAt":1}],"autoBoost":{"on":true,"sats":21,"limit":2100,"at":5}}"""
        assertEquals(AutoBoostDoc(true, 21, 2_100, 5), kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(ListDoc.serializer(), text).autoBoost)
    }

    @Test fun onlyMyFavoritesRidesTheBackupAndOlderVersionsStillReadIt() {
        // Reed, 2026-12-30: the switch is saved to Nostr with the other auto boost settings.
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
        val on = AutoBoostDoc(on = true, sats = 33, limit = 3_333, at = 40, favoritesOnly = true)
        val text = json.encodeToString(ListDoc.serializer(), ListDoc(autoBoost = on))
        assertEquals(on, json.decodeFromString(ListDoc.serializer(), text).autoBoost)
        // Off is left out, so a list written with it off reads the same as one from before the switch.
        assertFalse(json.encodeToString(ListDoc.serializer(), ListDoc(autoBoost = on.copy(favoritesOnly = false))).contains("favoritesOnly"))
        // A version before the switch reads the list (it ignores what it doesn't know), and the switch alone is a change.
        @kotlinx.serialization.Serializable data class OldAutoBoostDoc(val on: Boolean = false, val sats: Long = 33, val limit: Long = 3_333, val at: Long = 0)
        @kotlinx.serialization.Serializable data class OldListDoc(val autoBoost: OldAutoBoostDoc? = null)
        assertEquals(OldAutoBoostDoc(true, 33, 3_333, 40), json.decodeFromString(OldListDoc.serializer(), text).autoBoost)
        val off = on.copy(favoritesOnly = false)
        assertFalse(BackupMerge.fingerprint(side().copy(autoBoost = on)) == BackupMerge.fingerprint(side().copy(autoBoost = off)))
        assertFalse(BackupMerge.sameList(ListDoc(autoBoost = on), ListDoc(autoBoost = off)))
    }

    @Test fun pinsFollowTheSameRules() {
        // An unpin later than the pin wins; a pin later than the unpin wins; a tie keeps this phone's names.
        val m = BackupMerge.merge(
            side(pins = listOf(pin("p1", 10), pin("p2", 300), pin("p3", 50, "Fresh Name"))),
            remote(emptyList(), pins = listOf(pin("p3", 50, "Old Name"), pin("p4", 20)), unpinned = mapOf("playlist:p1" to 20, "playlist:p2" to 200)),
            now,
        )
        assertEquals(listOf("p3", "p4", "p2"), m.side.pins.map { it.guid })
        assertEquals("Fresh Name", m.side.pins.first().title)
    }

    @Test fun mergingTwiceChangesNothing() {
        val m = BackupMerge.merge(side(listOf(st("a", edited = 99), st("c")), gone = mapOf("x" to 5)), remote(listOf(st("a"), st("b")), gone = mapOf("y" to 7)), now)
        val again = BackupMerge.merge(m.side, Remote(m.list, m.side.stations.associate { it.id to StationDoc(station = it) }), now)
        assertEquals(m.side, again.side)
        assertTrue(BackupMerge.sameList(m.list, again.list))
    }

    @Test fun aRestoredStationComesBackEverywhere() {
        // Deleted at 100 on another phone; restored here, added again later than the delete.
        val restored = st("a", added = 101, edited = 101)
        val m = BackupMerge.merge(side(listOf(restored), gone = mapOf("a" to 100)), remote(emptyList(), gone = mapOf("a" to 100), docs = mapOf("a" to StationDoc(goneAt = 100))), now)
        assertEquals(listOf("a"), m.side.stations.map { it.id })
        // The other phone, which still has the deletion, takes it back.
        val other = BackupMerge.merge(side(gone = mapOf("a" to 100)), Remote(m.list, mapOf("a" to StationDoc(station = m.side.stations[0]))), now)
        assertEquals(listOf("a"), other.side.stations.map { it.id })
    }

    @Test fun oldDeletionsAreForgotten() {
        val m = BackupMerge.merge(side(gone = mapOf("old" to 1L, "new" to now)), Remote(null, emptyMap()), now + BackupMerge.FORGET_AFTER_MS - 5)
        assertEquals(setOf("new"), m.side.gone.keys)
    }

    @Test fun theGuardCatchesAStationLeftOutUnasked() {
        val before = ListDoc(listOf(ListEntry("a", 10), ListEntry("b", 10)))
        assertFalse(BackupMerge.dropsNothing(before, ListDoc(listOf(ListEntry("a", 10)))))
        assertTrue(BackupMerge.dropsNothing(before, ListDoc(listOf(ListEntry("a", 10)), gone = mapOf("b" to 11))))
    }

    // The notes.

    @Test fun aNoteIsAJsonObjectTheWebsiteCannotOpenAndComesBackWhole() {
        val doc = StationDoc(station = st("s1a2b3"))
        val text = BackupDocs.encodeStation(doc)
        assertTrue(Json.parseToJsonElement(text) is JsonObject)
        assertEquals(BackupDocs.Opened.Doc(doc), BackupDocs.decodeStation(text, "s1a2b3"))
        // A note about another station under this one's d is not this one's.
        assertEquals(BackupDocs.Opened.Bad, BackupDocs.decodeStation(text, "other"))
        assertEquals(BackupDocs.Opened.Newer, BackupDocs.decodeStation("""{"v":2,"z":""}""", "s1a2b3"))
        assertEquals(BackupDocs.Opened.Bad, BackupDocs.decodeList("""[["a","b"]]"""))
    }

    @Test fun aStationHoldsAbout200SongsAddedOneAtATime() {
        val rnd = Random(7)
        fun word() = (1..rnd.nextInt(3, 9)).map { ('a'..'z').random(rnd) }.joinToString("")
        fun uuid() = UUID(rnd.nextLong(), rnd.nextLong())
        fun song(): Song {
            val album = uuid().toString()
            val host = listOf("https://media.rssblue.com/", "https://op3.dev/e/https://www.wavlake.com/track/", "https://d12wklypp119aj.cloudfront.net/").random(rnd)
            return Song(uuid().toString(), album, "${word()} ${word()}", word(), "${word()} ${word()}",
                host + "art/" + uuid() + ".jpg", host + "audio/" + uuid() + ".mp3", feedUrl = "https://feeds.example.com/$album")
        }
        val big = st("s1").copy(sources = listOf(StationSource(StationSource.Kind.SONGS, songs = List(200) { song() })))
        val bytes = BackupDocs.bytes(BackupDocs.encodeStation(StationDoc(station = big)))
        assertTrue("200 songs took $bytes bytes", bytes <= BackupDocs.MAX_PLAINTEXT)
    }

    @Test fun onlyStationIdsThisAppMakesAreRead() {
        assertEquals("s0123abcd", BackupDocs.idOf("onlyboosts:station:s0123abcd"))
        assertNull(BackupDocs.idOf("onlyboosts:station:a b"))
        assertNull(BackupDocs.idOf("onlyboosts:settings"))
    }

    // Whole backups, two phones against the same relays.

    private val me = Key("ob-backup-test-member")
    private fun enc(text: String): String {
        val t = text.toByteArray(Charsets.UTF_8)
        val body = ByteArray(maxOf(32, t.size)).also { t.copyInto(it) }
        return Base64.getEncoder().encodeToString(byteArrayOf(2) + ByteArray(32) + byteArrayOf((t.size shr 8).toByte(), t.size.toByte()) + body + ByteArray(32))
    }
    private fun dec(c: String): String? {
        val b = try { Base64.getDecoder().decode(c) } catch (e: IllegalArgumentException) { return null }
        if (b.size < 99 || b[0] != 2.toByte()) return null
        return String(b, 35, ((b[33].toInt() and 0xff) shl 8) or (b[34].toInt() and 0xff), Charsets.UTF_8)
    }

    private inner class Signer(var opens: Boolean = true, var signs: Boolean = true) : FavoritesWriter.Signer {
        override val canDecrypt = true
        override suspend fun decrypt(ciphertext: String, prompt: Boolean) = if (opens) dec(ciphertext) else null
        override suspend fun encrypt(plaintext: String) = enc(plaintext)
        override suspend fun sign(template: FavoritesWriter.Template) = if (signs) me.sign(template) else null
    }

    /** The relays: the newest note under each d. */
    private val relay = HashMap<String, NostrEvent>()
    private var trusted = true
    private var lands = true
    private val published = mutableListOf<NostrEvent>()
    private var clockS = 1_000L

    private class Mem : StationSync.Opened {
        val m = HashMap<String, Pair<String, String>>()
        override fun get(d: String, eventId: String) = m[d]?.takeIf { it.first == eventId }?.second
        override fun put(d: String, eventId: String, plaintext: String) { m[d] = eventId to plaintext }
    }

    private fun sync(local: Side, signer: Signer = Signer(), opened: StationSync.Opened = Mem()) = runBlocking {
        clockS += 5
        StationSync(
            StationSync.Deps(
                pubkey = me.pk, signer = signer,
                read = { ds -> RelayReader.Each(trusted, relay.filterKeys { it in ds }) },
                publish = { ev ->
                    published += ev
                    if (lands) relay[ev.tags.first { it[0] == "d" }[1]] = ev
                    FavoritesWriter.PublishResult(lands, emptyList())
                },
                opened = opened,
                nowMs = { clockS * 1000 },
            ),
        ).run(local)
    }

    private fun plain(d: String) = dec(relay[d]!!.content)!!

    @Test fun aReorderReachesTheOtherPhone() {
        val a1 = sync(side(listOf(st("a"), st("b"), st("c")), pins = listOf(pin("x", 5), pin("y", 6))))
        assertEquals(StationSync.Status.SAVED, a1.status)
        val b1 = sync(side(emptyList()))
        // Phone A drags c to the top and y above x; one save carries both orders.
        val moved = a1.merged!!.side.let { s ->
            s.copy(stations = listOf(s.stations[2], s.stations[0], s.stations[1]), pins = s.pins.reversed(), stationsOrderedAt = clockS * 1000, pinsOrderedAt = clockS * 1000)
        }
        assertEquals(StationSync.Status.SAVED, sync(moved).status)
        // Phone B, which last saw the old order and set none of its own, takes the new one.
        val b2 = sync(b1.merged!!.side)
        assertEquals(listOf("c", "a", "b"), b2.merged!!.side.stations.map { it.id })
        assertEquals(listOf("y", "x"), b2.merged!!.side.pins.map { it.guid })
        // And A, syncing again, keeps it: nothing to write.
        assertEquals(StationSync.Status.UNCHANGED, sync(moved).status)
    }

    @Test fun twoPhonesStayTogether() {
        // Phone A: the radio and a station of its own; the account has no backup yet.
        val a1 = sync(side(listOf(Stations.stock(), st("s1", "Late Night")), pins = listOf(pin("p1", 5))))
        assertEquals(StationSync.Status.SAVED, a1.status)
        assertEquals(setOf(BackupDocs.LIST_D, BackupDocs.stationD(Station.RADIO_ID), BackupDocs.stationD("s1")), relay.keys)
        relay.values.forEach { ev ->
            assertEquals(BackupDocs.KIND, ev.kind)
            assertEquals(listOf("d", "alt"), ev.tags.map { it[0] })
            assertTrue(ev.verify())
        }

        // Phone B, new: its untouched radio offers nothing; it gets both stations and the pin.
        val b1 = sync(side(listOf(Stations.stock())))
        assertEquals(StationSync.Status.UNCHANGED, b1.status)
        assertEquals(listOf(Station.RADIO_ID, "s1"), b1.merged!!.side.stations.map { it.id })
        assertEquals(listOf("p1"), b1.merged!!.side.pins.map { it.guid })

        // B renames Late Night; A, which never changed it, gets the new name.
        val renamed = b1.merged!!.side.stations[1].copy(name = "Later Night", editedAt = clockS * 1000)
        assertEquals(StationSync.Status.SAVED, sync(b1.merged!!.side.copy(stations = listOf(b1.merged!!.side.stations[0], renamed))).status)
        val a2 = sync(a1.merged!!.side)
        assertEquals("Later Night", a2.merged!!.side.stations.first { it.id == "s1" }.name)

        // A deletes it: the station's own note becomes a tombstone, and B loses it too.
        published.clear()
        val gone = a2.merged!!.side.let { it.copy(stations = it.stations.filterNot { s -> s.id == "s1" }, gone = mapOf("s1" to clockS * 1000)) }
        assertEquals(StationSync.Status.SAVED, sync(gone).status)
        assertTrue(BackupDocs.decodeStation(plain(BackupDocs.stationD("s1")), "s1").let { it is BackupDocs.Opened.Doc && it.doc.station == null })
        assertEquals(listOf(Station.RADIO_ID), sync(b1.merged!!.side).merged!!.side.stations.map { it.id })
    }

    private fun syncFresh(local: Side) = runBlocking {
        clockS += 5
        StationSync(
            StationSync.Deps(
                pubkey = me.pk, signer = Signer(),
                read = { ds -> RelayReader.Each(trusted, relay.filterKeys { it in ds }) },
                publish = { ev -> published += ev; relay[ev.tags.first { it[0] == "d" }[1]] = ev; FavoritesWriter.PublishResult(true, emptyList()) },
                opened = Mem(), nowMs = { clockS * 1000 }, freshLogin = true,
            ),
        ).run(local)
    }

    @Test fun loggingInToAnAccountWithABackupReplacesWhatWasMadeLoggedOut() {
        // Reed, 2026-12-21: logged in, logged out, looked around (tuned the radio, made a station, pinned), logged in.
        sync(side(listOf(Stations.stock().copy(addedAt = 5, editedAt = 5), st("s1", "Late Night")), pins = listOf(pin("p1", 5))))
        published.clear()
        val tweaked = Stations.stock().copy(name = "Tweaked", editedAt = clockS * 1000 + 999)
        val r = syncFresh(side(listOf(tweaked, st("mine", "Made Logged Out", added = clockS * 1000)), pins = listOf(pin("p9", clockS * 1000))))
        assertTrue(r.replaced)
        // One radio, the account's; no second copy of anything.
        assertEquals(listOf(Station.RADIO_ID, "s1"), r.merged!!.side.stations.map { it.id })
        assertEquals(Station.RADIO_NAME, r.merged!!.side.stations[0].name)
        assertEquals(listOf("p1"), r.merged!!.side.pins.map { it.guid })
        // What was made here waits to be brought back; a tweak to the radio is not a station of its own.
        assertEquals(listOf("mine"), r.setAside.map { it.id })
        // And the account is not written to.
        assertTrue(published.isEmpty())
    }

    @Test fun theStartingStationsStayPinnedOnANewAccountAndGiveWayToAnAccountsOwn() {
        // A new account: the three stations a phone starts with become its first backup, pinned as they were.
        val fresh = syncFresh(side(Stations.defaults()))
        assertFalse(fresh.replaced)
        assertEquals(Stations.defaults(), fresh.merged!!.side.stations)
        assertTrue(fresh.merged!!.side.stations.all { it.pinned })
        // An account with its own stations: those replace the phone's untouched ones, and none is set aside.
        relay.clear(); published.clear()
        sync(side(listOf(st("s1", "Late Night"))))
        val back = syncFresh(side(Stations.defaults()))
        assertTrue(back.replaced)
        assertEquals(listOf("s1"), back.merged!!.side.stations.map { it.id })
        assertTrue(back.setAside.isEmpty())
    }

    @Test fun aBoostMessageReachesTheOtherPhone() {
        val a1 = sync(side(listOf(st("a"))))
        val b1 = sync(side(emptyList()))
        assertEquals(StationSync.Status.SAVED, sync(a1.merged!!.side.copy(boostMessage = "Great track!", boostMessageAt = clockS * 1000)).status)
        assertEquals("Great track!", sync(b1.merged!!.side).merged!!.side.boostMessage)
    }

    @Test fun loggingInKeepsThePhonesBoostMessageOnlyWhereTheAccountHasNone() {
        // An account with a message: its message replaces the one set while logged out.
        sync(side(listOf(st("s1"))).copy(boostMessage = "The account's", boostMessageAt = 5))
        val r = syncFresh(side(listOf(st("mine"))).copy(boostMessage = "Set logged out", boostMessageAt = clockS * 1000))
        assertTrue(r.replaced)
        assertEquals("The account's", r.merged!!.side.boostMessage)
        // An account whose backup has none: the phone's is kept, and saved to it.
        relay.clear(); published.clear()
        sync(side(listOf(st("s1"))))
        val k = syncFresh(side(listOf(st("mine"))).copy(boostMessage = "Set logged out", boostMessageAt = clockS * 1000))
        assertTrue(k.replaced)
        assertEquals("Set logged out", k.merged!!.side.boostMessage)
        assertEquals("Set logged out", (BackupDocs.decodeList(plain(BackupDocs.LIST_D)) as BackupDocs.Opened.Doc).doc.boostMessage)
    }

    @Test fun autoBoostSettingsReachTheOtherPhoneAndLoggingInKeepsThePhonesOnlyWhereTheAccountHasNone() {
        val a1 = sync(side(listOf(st("a"))))
        val b1 = sync(side(emptyList()))
        val on = AutoBoostDoc(on = true, sats = 21, limit = 2_100, at = clockS * 1000)
        assertEquals(StationSync.Status.SAVED, sync(a1.merged!!.side.copy(autoBoost = on)).status)
        assertEquals(on, sync(b1.merged!!.side).merged!!.side.autoBoost)
        // Logging in to that account: its settings replace the ones made logged out.
        val r = syncFresh(side(listOf(st("mine"))).copy(autoBoost = AutoBoostDoc(on = false, sats = 99, limit = 990, at = clockS * 1000 + 5)))
        assertTrue(r.replaced)
        assertEquals(on, r.merged!!.side.autoBoost)
        // An account whose backup has none: the phone's are kept, and saved to it.
        relay.clear(); published.clear()
        sync(side(listOf(st("s1"))))
        val phone = AutoBoostDoc(on = true, sats = 33, limit = 3_333, at = clockS * 1000)
        val k = syncFresh(side(listOf(st("mine"))).copy(autoBoost = phone))
        assertTrue(k.replaced)
        assertEquals(phone, k.merged!!.side.autoBoost)
        assertEquals(phone, (BackupDocs.decodeList(plain(BackupDocs.LIST_D)) as BackupDocs.Opened.Doc).doc.autoBoost)
    }

    @Test fun loggingInToAnAccountWithNoBackupKeepsWhatWasMadeLoggedOut() {
        val r = syncFresh(side(listOf(Stations.stock(), st("mine")), pins = listOf(pin("p9", 7))))
        assertFalse(r.replaced)
        assertEquals(StationSync.Status.SAVED, r.status)
        assertEquals(listOf(Station.RADIO_ID, "mine"), r.merged!!.side.stations.map { it.id })
        assertTrue(r.setAside.isEmpty())
        assertTrue(relay.containsKey(BackupDocs.stationD("mine")))
    }

    @Test fun nothingChangedWritesNothing() {
        val first = sync(side(listOf(st("s1"))))
        published.clear()
        val again = sync(first.merged!!.side)
        assertEquals(StationSync.Status.UNCHANGED, again.status)
        assertTrue(published.isEmpty())
    }

    @Test fun aReadThatCannotBeBelievedWritesNothing() {
        trusted = false
        assertEquals(StationSync.Status.DEGRADED, sync(side(listOf(st("s1")))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aBackupThisSignerCannotOpenIsNeverWrittenOver() {
        sync(side(listOf(st("s1"))))
        published.clear()
        val r = sync(side(listOf(st("s2"))), Signer(opens = false))
        assertEquals(StationSync.Status.LOCKED, r.status)
        assertNull(r.merged)
        assertTrue(published.isEmpty())
    }

    @Test fun aBackupANewerVersionWroteIsNeverWrittenOver() {
        relay[BackupDocs.LIST_D] = me.sign(BackupDocs.KIND, listOf(listOf("d", BackupDocs.LIST_D)), enc("""{"v":9,"z":"x"}"""), 100)
        assertEquals(StationSync.Status.NEWER, sync(side(listOf(st("s1")))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aNoteBySomeoneElseIsNotRead() {
        val other = Key("someone-else")
        relay[BackupDocs.LIST_D] = other.sign(BackupDocs.KIND, listOf(listOf("d", BackupDocs.LIST_D)), enc(BackupDocs.encodeList(ListDoc())), 100)
        assertEquals(StationSync.Status.LOCKED, sync(side(listOf(st("s1")))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aSignerThatSaysNoPublishesNothing() {
        assertEquals(StationSync.Status.SIGNER, sync(side(listOf(st("s1"))), Signer(signs = false)).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aNoteNoRelayTookIsNotCountedSaved() {
        lands = false
        val r = sync(side(listOf(st("s1"))))
        assertEquals(StationSync.Status.PARTLY, r.status)
        assertEquals(2, r.unsent)
    }

    @Test fun aStationTooBigIsKeptOffTheAccountAndTheRestIsSaved() {
        val huge = st("big").copy(sources = listOf(StationSource(StationSource.Kind.SONGS, songs = List(3000) {
            Song(UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString(), "x", "y", null, "https://a.example/" + UUID.randomUUID())
        })))
        val r = sync(side(listOf(st("small"), huge)))
        assertEquals(StationSync.Status.PARTLY, r.status)
        assertEquals(listOf("big"), r.tooBig)
        assertFalse(relay.containsKey(BackupDocs.stationD("big")))
        val list = (BackupDocs.decodeList(plain(BackupDocs.LIST_D)) as BackupDocs.Opened.Doc).doc
        assertEquals(listOf("small"), list.stations.map { it.id })
        // The phone keeps it.
        assertEquals(listOf("small", "big"), r.merged!!.side.stations.map { it.id })
    }

    @Test fun anOpenedNoteIsNotOpenedAgain() {
        sync(side(listOf(st("s1"))))
        val opened = Mem()
        var asked = 0
        val counting = object : FavoritesWriter.Signer {
            override val canDecrypt = true
            override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? { asked++; return dec(ciphertext) }
            override suspend fun encrypt(plaintext: String) = enc(plaintext)
            override suspend fun sign(template: FavoritesWriter.Template) = me.sign(template)
        }
        runBlocking {
            val deps = StationSync.Deps(me.pk, counting, { ds -> RelayReader.Each(true, relay.filterKeys { it in ds }) },
                { FavoritesWriter.PublishResult(true, emptyList()) }, opened, nowMs = { clockS * 1000 })
            StationSync(deps).run(side())
            val first = asked
            StationSync(deps).run(side())
            assertEquals(first, asked)
        }
    }
}
