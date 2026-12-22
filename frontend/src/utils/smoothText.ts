/** 한 번에 꺼내는 양: 밀린 글자의 1/6 (최소 1자). 덩어리는 약 0.1초에 풀고, 많이 밀리면 빨리 따라잡음 */
const DRAIN_DIVISOR = 6

export interface SmoothText {
  /** 받은 토큰을 쌓음. 화면 갱신 주기마다 조금씩 write 로 나감 */
  push(text: string): void
  /** 쌓인 글자를 모두 바로 내보냄 (도구·카드·완료·실패 이벤트 전에 불러 순서를 지킴) */
  flush(): void
  /** 쌓인 글자를 버림 (다른 대화로 옮김) */
  cancel(): void
}

/**
 * 몰려 오는 토큰을 고르게 보여 줍니다.
 *
 * LLM 토큰은 1~3글자씩 여러 개가 한꺼번에 왔다가 잠시 쉬는 식으로 와서(측정: 간격 중간값 3ms, 90% 34ms),
 * 받는 대로 붙이면 글이 덩어리로 튀어나옵니다. 받은 글자를 쌓아 두고 화면 갱신(requestAnimationFrame)마다 나눠 붙입니다.
 * 움직임 줄이기 설정이거나 탭이 가려져 있으면(갱신이 멈춤) 받는 대로 붙입니다.
 */
export function createSmoothText(write: (text: string) => void): SmoothText {
  let pending: string[] = []
  let frame: number | null = null
  const reduceMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false

  function stop() {
    if (frame !== null) {
      cancelAnimationFrame(frame)
      frame = null
    }
  }

  function tick() {
    frame = null
    const count = Math.max(1, Math.ceil(pending.length / DRAIN_DIVISOR))
    write(pending.splice(0, count).join(''))
    if (pending.length > 0) {
      frame = requestAnimationFrame(tick)
    }
  }

  function flush() {
    stop()
    if (pending.length > 0) {
      write(pending.join(''))
      pending = []
    }
  }

  return {
    push(text) {
      if (reduceMotion || document.hidden) {
        flush()
        write(text)
        return
      }
      pending.push(...Array.from(text)) // 글자 단위 (이모지처럼 두 칸짜리 문자도 쪼개지 않음)
      frame ??= requestAnimationFrame(tick)
    },
    flush,
    cancel() {
      stop()
      pending = []
    },
  }
}
