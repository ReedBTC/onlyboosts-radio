# Favorites: The App's Rules For Reading And Writing Kind 10333

The website's `~/onlyboosts-web/docs/favorites.md` is the authority. This file records what OB-web's review
(2026-12-12) requires of the app as a second OnlyBoosts writer. Step 1 (read only) may be built now; step 2
(writing) is built to these rules, reviewed by the Coordinator, tested on a throwaway npub, and used on Reed's list
only on his go. His list was wiped by other apps on 2026-11-18 and 2026-12-10.

## Reading

- Read set: nos.lol, relay.primal.net, relay.ditto.pub, plus the member's NIP-65 write relays. Never damus (it hangs).
- Trusted once two relays have answered (EOSE), then 1.5 s grace for the rest; a newer copy among them still wins.
  When no list has arrived by the end of the grace, keep waiting to the 6 s timeout (waitWhenEmpty).
  A CLOSED is a refusal, not evidence of an empty list. Signatures are verified; newest `created_at` wins, a tie
  goes to the lowest id.
- **An untrusted read is null, never an empty list.** Only a trusted read with nothing held is empty.
- Names: `POST /api/v1/favorites/resolve`, capped at 500 feeds, 500 items, 100 publishers a request; once per read.
- Audio: each feed's own RSS, fetched by the phone.

## The Merge

- A Kotlin port of `assets/js/favorites-merge.js` at **ca652a9** (record it in a PROVENANCE file).
- Tested on the spec's 31 vectors using **the expectation each vector asserts**, not the JS output; plus the two
  issue #37 regressions in `scripts/test-favorites-merge.mjs`; plus a differential test of random lists through
  Kotlin and through node, comparing output tags byte for byte.
- Re-port only from the site's file at the SHA OB-web names, never from a PR branch.

## Non-Negotiable Guards

1. Never publish on an untrusted read. Never create a list at sign-in.
2. The device floor: the newest list read or published, kept whole, read beside the relays, newest first; never
   moved down; never to a list more than 15 minutes ahead; moved only to a list that is not shrunk and could be
   checked, the member's own removals in that cycle excepted.
3. Shrink (at least 3 gone AND more than half) and uncheckable both refuse. Compare against every older version
   the read can see, not just the floor.
4. Pre-sign: would-drop, not-applied, an opaque private half carried byte for byte, private-unread,
   would-disclose. mixed-list and needs-mode refuse. A stored Public/Private setting never licenses moving a
   private entry public.
5. Refuse a signed event whose pubkey is not the account's (Amber holds several accounts).
6. A 60 s bound on every signer call; one cycle at a time; superseded checks before encrypting, around signing and
   before every store write. A signed event found after a process restart is never published if a newer read
   exists: re-read and re-plan.
7. Timestamp `max(now, newest + 1)`; refuse a list more than 15 minutes ahead (future-list).
8. The hydrate pass: adopt both halves and let the merge record claims before the change pass, and hand the change
   pass that baseline.
9. Record the baseline and move the floor only on an `OK true`.

**Keep is required (the blocker).** A refusal needs a way out: the app offers **Keep N** (the newest list becomes
the floor) and **Not now**. Put back and the downloads may wait.

## Known Gaps Not To Reproduce

- Keep a high-water mark: the largest counted list this device has seen; a list under half of it is a shrink even
  when each step was small.
- An uncheckable Keep leaves the high-water mark alone.
- On a fresh install, open two or three older private versions when Amber allows it without prompts.
- Decide deliberately whether the floor survives a reinstall (currently: excluded from backup, so it does not).

## Publishing

relay.onlyboosts.social (OnlyBoosts' own relay, first; publish only, not in the read set, and for a list its OK alone neither
lands a publish nor starts the grace period, as on the site), nos.lol, relay.damus.io, relay.primal.net,
relay.ditto.pub, relay.snort.social, plus NIP-65 write relays; return
1.5 s after the first `OK true`. NIP-44 through Amber only, never NIP-04; a signer without NIP-44 is
read-and-carry. No client tag on the list (not in the spec, and it would publish which app a member uses).
