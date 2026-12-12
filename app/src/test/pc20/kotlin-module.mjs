// The Kotlin merge (Merge.kt), exposed with the same exports as the site's favorites-merge.js.
// Each call goes synchronously to the bridge MergeConformanceTest runs on localhost (OB_BRIDGE).
import { execFileSync } from 'node:child_process';

const URL = process.env.OB_BRIDGE;
if (!URL) throw new Error('OB_BRIDGE is not set: run this through MergeConformanceTest');

export function call(fn, args) {
  const out = execFileSync('curl', ['-s', '-S', '-X', 'POST', '--data-binary', '@-', URL], {
    input: JSON.stringify({ fn, args }),
    maxBuffer: 64 * 1024 * 1024,
  }).toString('utf8');
  const r = JSON.parse(out);
  if ('error' in r) throw new Error('Kotlin: ' + r.error);
  return r.ok;
}

export const KIND = 10333;
export const ALT = 'PC 2.0 Favorites';
export const VISIBILITY = 'visibility';
export const PRIVATE_PLAINTEXT_MAX = 60_000;

export const feedGuidOf = (identifier) => call('feedGuidOf', [identifier ?? null]);
export const feedIdOf = (guid) => call('feedIdOf', [guid]);
export const itemIdOf = (tag) => call('itemIdOf', [tag ?? null]);
export const keyOf = (entry) => call('keyOf', [entry.id, entry.feed ?? null]);
export const itemClaim = (itemId, feedGuid) => call('itemClaim', [itemId, feedGuid ?? null]);
export const kindOf = (identifier) => call('kindOf', [typeof identifier === 'string' ? identifier : null]);
export const kindOfTag = (tag) => call('kindOfTag', [tag ?? null]);
export function parseTags(tags) {
  const r = call('parseTags', [tags ?? []]);
  return { ...r, favorited: new Map(r.favorited) };
}
export const parse = (event, readPrivate = null) => ({
  ...parseTags(event?.tags ?? []),
  content: event?.content ?? '',
  private: readPrivate,
});
export const plaintextBytes = (text) => call('plaintextBytes', [text]);
export const encodePlaintext = (tags) => call('encodePlaintext', [tags ?? []]);
export const decodePlaintext = (text) => call('decodePlaintext', [text]);
export const statedVisibility = (tags) => call('statedVisibility', [tags ?? []]);

/** Production's seam: the private half crosses decrypted; `codec`, when given, is applied here around it. */
export function plan(input) {
  const { codec, ...rest } = input;
  const content = rest.read?.content ?? '';
  const readPrivate = codec ? (rest.read ? codec.decode(content) : null) : (rest.readPrivate ?? null);
  const r = call('plan', { ...rest, readPrivate });
  if (r.publish && codec) {
    r.publish = {
      kind: KIND,
      tags: r.publish.tags,
      content: r.publish.content === null ? codec.encode(decodePlaintext(r.publish.privatePlaintext)) : r.publish.content,
    };
  }
  return r;
}
