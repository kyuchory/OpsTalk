import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { fetchNotifications } from '@/api/notifications'
import type { Notification } from '@/api/types'
import { connectNotifications } from '@/sse/notificationStream'

export type StreamStatus = 'idle' | 'connecting' | 'open' | 'reconnecting'

/** 화면에 남겨 두는 최대 알림 수 (오래된 것부터 버림) */
const MAX_ITEMS = 200
/** 브라우저가 재연결을 포기했을 때 다시 시도하기까지 */
const RETRY_DELAY_MS = 5000

/**
 * 실시간 알림 (docs/10 6장).
 * 시작: 최근 50개를 목록 API 로 채운 뒤 SSE 연결. 같은 id 는 한 번만 담음.
 */
export const useNotificationsStore = defineStore('notifications', () => {
  /** id 오름차순 */
  const items = ref<Notification[]>([])
  const status = ref<StreamStatus>('idle')
  const loadError = ref<string | null>(null)

  let close: (() => void) | null = null
  let retryTimer: ReturnType<typeof setTimeout> | null = null
  let started = false

  /** 화면 표시용: 최신이 위 */
  const latestFirst = computed(() => [...items.value].reverse())

  /** 마지막으로 받은 알림 id (없으면 0) */
  const lastId = computed(() => items.value.at(-1)?.id ?? 0)

  /** 주문별 가장 최근 알림 (확인 카드의 "주문 1023 · 확정됨" 표시에 사용, 23) */
  const latestByOrder = computed(() => {
    const map = new Map<number, Notification>()
    for (const n of items.value) {
      if (n.orderId !== null) {
        map.set(n.orderId, n) // 오름차순이라 나중 것이 덮어씀
      }
    }
    return map
  })

  function latestForOrder(orderId: number): Notification | undefined {
    return latestByOrder.value.get(orderId)
  }

  /** 새 알림을 id 순서대로 합침. 이미 있는 id 는 무시 */
  function add(incoming: Notification[]) {
    const known = new Set(items.value.map((n) => n.id))
    const fresh = incoming.filter((n) => !known.has(n.id))
    if (fresh.length === 0) {
      return
    }
    items.value = [...items.value, ...fresh].sort((a, b) => a.id - b.id).slice(-MAX_ITEMS)
  }

  /** 로그인 후 한 번. 여러 번 불러도 연결은 하나 */
  async function start() {
    if (started) {
      return
    }
    started = true
    status.value = 'connecting'
    await catchUp()
    if (started) {
      open()
    }
  }

  /** 로그아웃·화면 이탈 */
  function stop() {
    started = false
    close?.()
    close = null
    if (retryTimer) {
      clearTimeout(retryTimer)
      retryTimer = null
    }
    status.value = 'idle'
  }

  /** 마지막 id 이후 놓친 알림을 목록 API 로 채움. 세션이 만료됐으면 여기서 401 → 로그인 화면 */
  async function catchUp() {
    try {
      add(await fetchNotifications(lastId.value))
      loadError.value = null
    } catch (e) {
      loadError.value = (e as { message?: string }).message ?? '알림을 불러오지 못했습니다.'
    }
  }

  /**
   * afterId 이후 알림을 목록 API 로 다시 받아 합침. 실시간 전송에서 빠진 알림 보완용
   * (확인 카드가 결과를 오래 기다릴 때). 실패하면 조용히 넘어감 (다음 확인 때 다시)
   */
  async function refreshFrom(afterId: number) {
    try {
      add(await fetchNotifications(afterId, 100))
    } catch {
      // 연결 상태는 스트림 쪽에서 보여 줌
    }
  }

  function open() {
    close = connectNotifications({
      onNotify: (n) => add([n]),
      onOpen: () => {
        status.value = 'open'
      },
      onError: (closed) => {
        status.value = 'reconnecting'
        if (closed) {
          scheduleRetry()
        }
      },
    })
  }

  /**
   * 브라우저가 재연결을 포기한 경우. 새 EventSource 는 Last-Event-ID 를 보내지 않으므로
   * 놓친 알림을 목록 API 로 먼저 채우고 다시 연결합니다.
   */
  function scheduleRetry() {
    close?.()
    close = null
    retryTimer = setTimeout(async () => {
      retryTimer = null
      await catchUp()
      if (started) {
        open()
      }
    }, RETRY_DELAY_MS)
  }

  return {
    items,
    latestFirst,
    lastId,
    status,
    loadError,
    latestForOrder,
    refreshFrom,
    start,
    stop,
  }
})
