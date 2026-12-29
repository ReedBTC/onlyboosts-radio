# Boost Vectors

`app/src/test/resources/boost-vectors.json` is generated here from the website's shipped JavaScript, so that
`BoostRulesTest` holds the app's port of the boost rules to the site's own output.

## Sources

The files under `login-widget/` and `assets/` are copies of `~/onlyboosts-web` main, taken read-only with
`git show`. `eb-pure.js`, `bg-pure.js` and `ks-pure.js` are the pure functions of `externalBoost.js`,
`boostagram.js` and `keysendLookup.js` with their browser imports removed; the function bodies are unchanged.
`distributeSats` and `minBoostSats` in `eb-pure.js` come from main at 174d0851 (every split gets at least one sat);
the `minBoost` vectors and the extra `distribute` cases, the site's own 4,000-case set from `test-song-boost.mjs`
among them, use their own seed, so the vectors after them are unchanged.
`mention-search.js` (the @mention rules, `docs/mentions.md`) is a whole copy of `assets/js/mention-search.js`; it imports
nothing, and only its pure functions are called here, never the Primal socket. `gif.js` was taken again on 2026-12-29
for its whole-link cut, which keeps a `nostr:` mention whole since 2026-12-21. The mention cases use fictional people,
whose keys come from their own number source in `gen.mjs`, and `MentionsTest` holds the app to them. The copy's
comments use fictional names where the site's give real people's as examples; its code is unchanged.
`externalBoostagram.js` comes from `note-format` (0cef1dde, the 2026-12-28 note format with the 2026-12-29 headline) until that merges. `episode-link.js` is a whole copy of `assets/js/episode-link.js`. `boost-amounts.js` comes from the `boost-amounts` branch, which had not merged when these were taken. `value-block.js` (who a boost pays, `fromApiValue`) is a whole copy of `assets/js/value-block.js`.

## Regenerating

After the site changes one of these rules, copy the changed file in again, then run:

```
node tools/boost-vectors/gen.mjs app/src/test/resources/boost-vectors.json
```

A test that fails afterwards is a rule the app has to follow.
