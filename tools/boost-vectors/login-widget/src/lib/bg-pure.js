export function bolt11PaymentHash(invoice) {
  const CHARSET = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l'
  const str = invoice.toLowerCase()
  const sep = str.lastIndexOf('1')
  if (sep < 0) return null

  const dataStr = str.slice(sep + 1, str.length - 6)
  const words = []
  for (const c of dataStr) {
    const v = CHARSET.indexOf(c)
    if (v < 0) break
    words.push(v)
  }

  let i = 7  // skip 35-bit timestamp (7 × 5-bit words)

  while (i + 2 < words.length) {
    const tag = words[i]
    const len = (words[i + 1] << 5) | words[i + 2]
    i += 3
    if (i + len > words.length) break

    if (tag === 1 && len === 52) {
      const fieldWords = words.slice(i, i + 52)
      const bytes = []
      let acc = 0, bits = 0
      for (const w of fieldWords) {
        acc = (acc << 5) | w
        bits += 5
        if (bits >= 8) {
          bits -= 8
          bytes.push((acc >> bits) & 0xff)
        }
      }
      const hex = bytes.map(b => b.toString(16).padStart(2, '0')).join('')
      // Belt-and-braces: even though len === 52 above implies 32
      // bytes implies 64 hex chars, validate explicitly so a
      // future refactor of the loop can't slip a malformed string
      // out into the kind 30078 `d` tag where a hostile lnurl
      // server could pollute downstream dedup.
      return /^[0-9a-f]{64}$/.test(hex) ? hex : null
    }
    i += len
  }
  return null
}


export function bolt11AmountMsats(invoice) {
  const m = /^lnbc(\d+)([munp])?1/i.exec(String(invoice || '').toLowerCase())
  if (!m) return null
  const value = Number(m[1])
  if (!Number.isSafeInteger(value) || value <= 0) return null
  // 1 BTC = 1e11 msat. The multiplier scales the value down from whole bitcoin.
  switch (m[2]) {
    case 'm': return value * 1e8
    case 'u': return value * 1e5
    case 'n': return value * 100
    // pico-bitcoin is the only unit finer than a msat, so it must be a
    // multiple of 10 to name a whole number of them.
    case 'p': return value % 10 === 0 ? value / 10 : null
    case undefined: return value * 1e11
    default: return null
  }
}


export const LUD16_RE = /^[a-zA-Z0-9_.+-]+@([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,}$/
