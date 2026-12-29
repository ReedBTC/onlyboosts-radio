# Boost Vectors

`app/src/test/resources/boost-vectors.json` is generated here from the website's shipped JavaScript, so that
`BoostRulesTest` holds the app's port of the boost rules to the site's own output.

## Sources

The files under `login-widget/` and `assets/` are copies of `~/onlyboosts-web` main, taken read-only with
`git show`. `eb-pure.js`, `bg-pure.js` and `ks-pure.js` are the pure functions of `externalBoost.js`,
`boostagram.js` and `keysendLookup.js` with their browser imports removed; the function bodies are unchanged.
`externalBoostagram.js` comes from `note-format` (0cef1dde, the 2026-12-28 note format with the 2026-12-29 headline) until that merges. `episode-link.js` is a whole copy of `assets/js/episode-link.js`. `boost-amounts.js` comes from the `boost-amounts` branch, which had not merged when these were taken. `value-block.js` (who a boost pays, `fromApiValue`) is a whole copy of `assets/js/value-block.js`.

## Regenerating

After the site changes one of these rules, copy the changed file in again, then run:

```
node tools/boost-vectors/gen.mjs app/src/test/resources/boost-vectors.json
```

A test that fails afterwards is a rule the app has to follow.
