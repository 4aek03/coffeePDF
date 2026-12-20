// Пачка плиток в одном файле: так их передача по Bluetooth идёт одним заходом.
// Формат: 4 байта (длина заголовка, little-endian) + заголовок JSON [[имя, длина], …] в UTF-8 + сами файлы подряд.
import { utf8Encode, utf8Decode } from './text'

export function packBundle(names, datas) {
  const head = utf8Encode(JSON.stringify(names.map((n, i) => [n, datas[i].length])))
  let total = 4 + head.length
  for (const d of datas) total += d.length
  const out = new Uint8Array(total)
  out[0] = head.length & 255
  out[1] = (head.length >> 8) & 255
  out[2] = (head.length >> 16) & 255
  out[3] = (head.length >> 24) & 255
  out.set(head, 4)
  let o = 4 + head.length
  for (const d of datas) {
    out.set(d, o)
    o += d.length
  }
  return out
}

/** [{ name, start, length }] — где в пачке лежит каждый файл. */
export function readBundleHead(bytes) {
  const n = bytes[0] | (bytes[1] << 8) | (bytes[2] << 16) | (bytes[3] << 24)
  const list = JSON.parse(utf8Decode(bytes.subarray(4, 4 + n)))
  const out = []
  let o = 4 + n
  for (const [name, length] of list) {
    out.push({ name, start: o, length })
    o += length
  }
  return out
}
