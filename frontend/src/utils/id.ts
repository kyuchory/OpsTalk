/**
 * 멱등성 키·clientMessageId 용 UUID v4.
 *
 * `crypto.randomUUID()` 는 보안 컨텍스트(https, localhost)에서만 있습니다. 다른 PC 에서
 * `http://192.168.x.x` 처럼 IP 로 접속하면 없어서 전송·저장 버튼이 조용히 실패하므로,
 * 그때는 어디서나 되는 `crypto.getRandomValues()` 로 같은 형식을 만듭니다.
 */
export function newId(): string {
  if (typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6]! & 0x0f) | 0x40 // 버전 4
  bytes[8] = (bytes[8]! & 0x3f) | 0x80 // RFC 4122 변형
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
