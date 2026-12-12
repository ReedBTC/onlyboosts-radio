#!/usr/bin/env node
// Random lists through the site's merge (site/favorites-merge.js) and the Kotlin port; every answer must be
// identical. N cases (default 1500) from SEED (default: the date), so a failure can be replayed.
import assert from 'node:assert/strict';
import * as R from './site/favorites-merge.js';
import * as K from './kotlin-module.mjs';

const N = Number(process.env.N ?? 1500);
const SEED = Number(process.env.SEED ?? 20261212);
let s = SEED >>> 0;
const rnd = () => { s = (s + 0x6d2b79f5) >>> 0; let t = s; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
const int = (n) => Math.floor(rnd() * n);
const pick = (a) => a[int(a.length)];
const chance = (p) => rnd() < p;

const FEEDS = ['f1', 'f2', 'f3', 'f4'];
const ITEMS = ['i1', 'i2', 'i3', 'https://x.example/ep?id=4&a=b', 'é😀"\\\n'];
const ARTISTS = ['p1', 'p2'];
const feedId = () => 'podcast:guid:' + pick(FEEDS);
const itemId = () => 'podcast:item:guid:' + pick(ITEMS);
const artistId = () => 'podcast:publisher:guid:' + pick(ARTISTS);
const MEDIA = ['music', 'podcast', 'music', ''];

function tag() {
  switch (int(16)) {
    case 0: case 1: return ['medium', pick(MEDIA)];
    case 2: return ['medium'];
    case 3: case 4: return ['i', feedId()];
    case 5: case 6: case 7: return ['i', feedId(), itemId()];
    case 8: return ['i', itemId()];
    case 9: return ['i', artistId()];
    case 10: return ['i', feedId(), pick(['garbage', '', 'podcast:guid:f9'])];
    case 11: return ['i', pick(['unknown:x', 'podcast:guid', ''])];
    case 12: return ['k', pick(['podcast:guid', 'podcast:item:guid', 'future:kind'])];
    case 13: return pick([['alt', R.ALT], ['visibility', pick(['public', 'private', 'weird'])]]);
    case 14: return ['t', 'x', 'y'];
    default: return ['i', feedId(), itemId(), 'extra'];
  }
}
const tags = (max) => Array.from({ length: int(max + 1) }, tag);

function local() {
  return Array.from({ length: int(4) }, () => {
    if (chance(0.15)) return { id: artistId(), medium: pick(MEDIA) };
    const g = { id: feedId(), medium: chance(0.1) ? null : pick(MEDIA), items: ITEMS.filter(() => chance(0.3)).map((i) => 'podcast:item:guid:' + i) };
    if (chance(0.6)) g.favorited = chance(0.7);
    return g;
  });
}
function keys() {
  const all = [...FEEDS.map((f) => 'podcast:guid:' + f), ...ARTISTS.map((a) => 'podcast:publisher:guid:' + a)];
  for (const f of FEEDS) for (const i of ITEMS) all.push('podcast:item:guid:' + i + ' @ ' + f);
  return all.filter(() => chance(0.12));
}
function input() {
  const pub = tags(9);
  const priv = chance(0.3) ? null : tags(6);
  const content = priv === null ? (chance(0.5) ? 'cipher-we-cannot-open' : '') : (priv.length || chance(0.5) ? 'cipher' : '');
  const x = {
    read: chance(0.05) ? null : { tags: pub, content },
    local: local(),
    baseline: { public: keys(), private: keys() },
    readPrivate: priv,
  };
  const m = int(4);
  if (m < 3) x.mode = ['public', 'private', null][m];
  if (chance(0.3)) x.canReadPrivate = chance(0.5);
  if (chance(0.4)) x.userChose = chance(0.5);
  return x;
}

const norm = (p) => ({ ...p, favorited: [...p.favorited] });
let ran = 0;
const seen = { published: 0, nothing: 0, privateWritten: 0, carriedOpaque: 0, emptiedPrivate: 0, publicEntries: 0 };
const fail = (what, i, e) => { console.log(`FAIL ${what} case ${i} (SEED=${SEED})\n${e.message.slice(0, 1500)}`); process.exit(1); };

for (let i = 0; i < N; i++) {
  const x = input();
  let want;
  try { want = R.plan(structuredClone(x)); assert.deepStrictEqual(K.plan(structuredClone(x)), want); } catch (e) { fail('plan', i, e); }
  const p = want.publish;
  if (!p) seen.nothing++; else {
    seen.published++;
    if (p.content === null) seen.privateWritten++;
    else if (p.content === '') seen.emptiedPrivate++;
    else seen.carriedOpaque++;
    if (p.tags.some((t) => t[0] === 'i')) seen.publicEntries++;
  }
  if (i % 5 === 0) {
    const t = [...(x.read?.tags ?? []), ...(x.readPrivate ?? [])];
    try { assert.deepStrictEqual(norm(K.parseTags(t)), norm(R.parseTags(t))); } catch (e) { fail('parseTags', i, e); }
  }
  ran++;
}

// The plaintext codec on hostile strings: controls, lone surrogates, astral characters, ?, quotes.
const weird = () => Array.from({ length: int(12) }, () => String.fromCharCode(pick([0, 1, 8, 9, 10, 12, 13, 31, 34, 39, 47, 63, 92, 127, 0x7f, 0xe9, 0x2028, 0xd800, 0xdc00, 0xfeff, 65 + int(26)]))).join('') + (chance(0.3) ? '😀' : '');
for (let i = 0; i < 300; i++) {
  const t = Array.from({ length: int(4) }, () => Array.from({ length: 1 + int(3) }, weird));
  try { assert.equal(K.encodePlaintext(t), R.encodePlaintext(t)); } catch (e) { fail('encodePlaintext', i, e); }
  const w = weird();
  try { assert.equal(K.plaintextBytes(w), R.plaintextBytes(w)); } catch (e) { fail('plaintextBytes', i, e); }
  const text = pick([R.encodePlaintext(t), '{}', '[1]', '[["a",1]]', '[["a"],"b"]', ' [ ] ', 'null', '[["a"]', w, '[["\\u003f"]]', "[['a']]", '[[a]]', '[["a",null]]', '[]x']);
  try { assert.deepStrictEqual(K.decodePlaintext(text), R.decodePlaintext(text)); } catch (e) { fail('decodePlaintext ' + JSON.stringify(text), i, e); }
}
console.log('outcomes', JSON.stringify(seen));
console.log(`differential: ${ran} plans and 300 codec rounds identical (SEED=${SEED})`);
