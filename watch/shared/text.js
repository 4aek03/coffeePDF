// Text helpers shared by the watch and the phone side (no TextEncoder/TextDecoder there).

export function utf8Encode(str) {
  const out = []
  for (let i = 0; i < str.length; i++) {
    let c = str.charCodeAt(i)
    if (c >= 0xd800 && c <= 0xdbff && i + 1 < str.length) {
      const d = str.charCodeAt(i + 1)
      if (d >= 0xdc00 && d <= 0xdfff) {
        c = 0x10000 + ((c - 0xd800) << 10) + (d - 0xdc00)
        i++
      }
    }
    if (c < 0x80) out.push(c)
    else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63))
    else if (c < 0x10000) out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63))
    else out.push(0xf0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63))
  }
  return Uint8Array.from(out)
}

// Decodes UTF-8. Returns null when strict=true and the bytes are not valid UTF-8.
export function utf8Decode(bytes, strict = false) {
  let s = ''
  let i = 0
  const n = bytes.length
  while (i < n) {
    const b = bytes[i]
    let cp
    let len
    if (b < 0x80) {
      cp = b
      len = 1
    } else if (b >= 0xc2 && b < 0xe0) {
      cp = b & 31
      len = 2
    } else if (b >= 0xe0 && b < 0xf0) {
      cp = b & 15
      len = 3
    } else if (b >= 0xf0 && b < 0xf5) {
      cp = b & 7
      len = 4
    } else {
      if (strict) return null
      s += '\ufffd'
      i++
      continue
    }
    if (i + len > n) {
      if (strict) return null
      break // cut in the middle of a character: drop the tail
    }
    let ok = true
    for (let k = 1; k < len; k++) {
      const c = bytes[i + k]
      if ((c & 0xc0) !== 0x80) {
        ok = false
        break
      }
      cp = (cp << 6) | (c & 63)
    }
    if (!ok) {
      if (strict) return null
      s += '\ufffd'
      i++
      continue
    }
    s += cp > 0xffff ? String.fromCharCode(0xd800 + ((cp - 0x10000) >> 10), 0xdc00 + ((cp - 0x10000) & 1023)) : String.fromCharCode(cp)
    i += len
    // build in pieces to avoid very long concatenation chains
  }
  return s
}

// Windows-1251 (old Russian .txt files)
const CP1251_HIGH =
  'ЂЃ‚ѓ„…†‡€‰Љ‹ЊЌЋЏђ‘’“”•–—\ufffd™љ›њќћџ\u00a0ЎўЈ¤Ґ¦§Ё©Є«¬\u00ad®Ї°±Ііґµ¶·ё№є»јЅѕї' +
  'АБВГДЕЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдежзийклмнопрстуфхцчшщъыьэюя'
export function cp1251Decode(bytes) {
  let s = ''
  for (let i = 0; i < bytes.length; i++) {
    const b = bytes[i]
    s += b < 0x80 ? String.fromCharCode(b) : CP1251_HIGH[b - 0x80]
  }
  return s
}

// Any text file -> JS string (UTF-8 with/without BOM, UTF-16 with BOM, else cp1251)
export function decodeTextFile(bytes) {
  if (bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf) return utf8Decode(bytes.subarray(3))
  if ((bytes[0] === 0xff && bytes[1] === 0xfe) || (bytes[0] === 0xfe && bytes[1] === 0xff)) {
    const le = bytes[0] === 0xff
    let s = ''
    for (let i = 2; i + 1 < bytes.length; i += 2) s += String.fromCharCode(le ? bytes[i] | (bytes[i + 1] << 8) : (bytes[i] << 8) | bytes[i + 1])
    return s
  }
  const u = utf8Decode(bytes, true)
  return u !== null ? u : cp1251Decode(bytes)
}

// Light Markdown -> readable plain text for a small screen
export function markdownToText(md) {
  return md
    .replace(/\r\n?/g, '\n')
    .replace(/```[^\n]*\n([\s\S]*?)```/g, '$1')
    .replace(/^#{1,6}\s*(.*)$/gm, (m, t) => '\n' + t.toUpperCase())
    .replace(/!\[([^\]]*)\]\([^)]*\)/g, '[картинка: $1]')
    .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
    .replace(/(\*\*|__)(.+?)\1/g, '$2')
    .replace(/(^|[^*])\*(?!\s)([^*\n]+)\*/g, '$1$2')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/^\s*[-*+]\s+/gm, '• ')
    .replace(/^\s*>\s?/gm, '│ ')
    .replace(/^\s*(-{3,}|\*{3,})\s*$/gm, '———')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

export function normalizeText(s) {
  return s.replace(/\r\n?/g, '\n').replace(/\u0000/g, '').replace(/\n{4,}/g, '\n\n\n')
}

export function formatSize(n) {
  if (n < 1024) return n + ' Б'
  if (n < 1024 * 1024) return Math.round(n / 1024) + ' КБ'
  return (n / 1024 / 1024).toFixed(1) + ' МБ'
}
