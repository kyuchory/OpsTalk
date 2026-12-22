import { defineStore } from 'pinia'
import { ref, toRaw } from 'vue'
import * as agentApi from '@/api/agent'
import type {
  ActionCard,
  ActionItem,
  ActionResult,
  ApiError,
  FollowUp,
  Notification,
} from '@/api/types'
import { useNotificationsStore } from '@/stores/notifications'
import { newId } from '@/utils/id'

/** 카드 하나의 화면 상태 */
export interface CardState {
  /** 지금 그리는 카드 (서버 사본 + 확인·거절·재시도 결과) */
  card: ActionCard
  /** 진행 중인 요청. 있으면 버튼을 모두 잠금 */
  pending: 'confirm' | 'reject' | 'retry' | null
  /** 카드 아래 안내 (서버 message 그대로) */
  error: string | null
  /**
   * itemNo → 그 항목을 마지막으로 실행할 때의 알림 id. 이보다 뒤의 알림만 항목 결과로 봄.
   * 항목마다 따로 둠: 실패 재시도는 실패 항목만 다시 실행하므로 성공 항목의 결과("확정됨")는 그대로 둬야 함.
   * 없으면 0 (기록에서 복원한 카드 → 받은 알림 중 최근 것)
   */
  noticeAfter: Record<number, number>
}

/** 다른 탭·요청이 이미 처리했거나 처리 결과를 모르는 경우 → 서버의 최신 카드로 다시 그림 */
const RELOAD_ON: ApiError['code'][] = [
  'ACTION_ALREADY_HANDLED',
  'IDEMPOTENCY_IN_PROGRESS',
  'IDEMPOTENCY_KEY_REUSED',
  'NETWORK_ERROR',
]
/** 다시 받아도 소용없는 오류 */
const GIVE_UP_ON: ApiError['code'][] = ['ACTION_NOT_FOUND', 'FORBIDDEN', 'UNAUTHENTICATED']
/** 다른 곳에서 실행 중인 카드(EXECUTING)를 다시 확인하는 간격 */
const POLL_MS = 2000

/**
 * 실행 뒤 결과 알림이 안 오면 목록 API 로 다시 받는 시점(ms). 보통 1~2초 안에 오므로 5초부터 봄.
 * 실시간 전송이 끊긴 사이 늦게 커밋된 알림을 보완 (트러블슈팅 12 "남은 것")
 */
const NOTICE_CHECKS_MS = [5000, 15000]
/** 최종 결과가 아닌 알림. 이것만 왔으면 아직 기다리는 중 */
const INTERIM_EVENTS = ['OrderRetryRequested']

/** 확정/보류 결과를 알림으로 받는 작업 (resultRef = 주문 ID). RECEIVE 의 resultRef 는 입고 ID */
const ORDER_ACTIONS: ActionCard['actionType'][] = ['ORDER', 'RETRY', 'SHIP', 'CANCEL']

/**
 * 확인 카드 상태 (docs/10 2장·7장). actionId → 카드.
 *
 * 채팅 메시지의 카드(서버 기록)는 그대로 두고 여기서 사본을 고칩니다. 채팅이 기록을 다시 불러와
 * 새 카드 객체를 넘기면 그때만 서버 값으로 덮습니다 (같은 객체로 다시 그려질 때는 유지).
 */
export const useActionsStore = defineStore('actions', () => {
  const cards = ref<Record<string, CardState>>({})
  /** actionId → 마지막으로 받은 서버 카드 객체 (같은 객체면 덮지 않음) */
  const sources = new Map<string, ActionCard>()
  const pollTimers = new Map<string, ReturnType<typeof setTimeout>>()
  const noticeTimers = new Set<ReturnType<typeof setTimeout>>()

  /** 카드를 등록하거나, 서버에서 새로 받은 카드면 덮어씀. 화면은 이 결과를 그림 */
  function track(card: ActionCard): CardState {
    const raw = toRaw(card)
    const existing = cards.value[card.actionId]
    if (existing && sources.get(card.actionId) === raw) {
      return existing
    }
    sources.set(card.actionId, raw)
    if (existing) {
      existing.card = copy(raw)
    } else {
      cards.value[card.actionId] = { card: copy(raw), pending: null, error: null, noticeAfter: {} }
    }
    watchExecuting(card.actionId)
    return cards.value[card.actionId]!
  }

  function get(actionId: string): CardState | undefined {
    return cards.value[actionId]
  }

  /** 확인 후 실행. 입고 후 재처리 제안이 오면 돌려줌 (채팅에 붙이는 건 카드 컴포넌트) */
  async function confirm(actionId: string, selectedItemNos: number[]) {
    return run(actionId, 'confirm', selectedItemNos, () =>
      agentApi.confirmAction(actionId, selectedItemNos),
    )
  }

  async function reject(actionId: string) {
    await run(actionId, 'reject', [], async () => {
      const { status } = await agentApi.rejectAction(actionId)
      return status
    })
  }

  async function retryFailed(actionId: string) {
    const failed = cards.value[actionId]?.card.items.filter((i) => i.status === 'FAILED') ?? []
    return run(
      actionId,
      'retry',
      failed.map((i) => i.itemNo),
      () => agentApi.retryFailedAction(actionId, newId()),
    )
  }

  /** 남은 시간이 끝남. 서버도 확인 시점에 EXPIRED 로 막고, 1분 안에 스케줄러가 같은 상태로 바꿈 */
  function expire(actionId: string) {
    const state = cards.value[actionId]
    if (state && state.card.status === 'PROPOSED' && state.pending === null) {
      state.card.status = 'EXPIRED'
    }
  }

  /**
   * 항목 옆에 보여 줄 알림 (확정·보류 등). 이 카드 실행 뒤에 온 그 주문의 가장 최근 알림.
   * 실행 직후 예전 알림(재처리 전 "보류")이 결과처럼 보이지 않게 noticeAfter 로 거름
   */
  function noticeFor(state: CardState, item: ActionItem): Notification | undefined {
    if (
      item.status !== 'DONE' ||
      !item.resultRef ||
      !ORDER_ACTIONS.includes(state.card.actionType)
    ) {
      return undefined
    }
    const orderId = Number(item.resultRef)
    if (!Number.isInteger(orderId)) {
      return undefined
    }
    const notice = useNotificationsStore().latestForOrder(orderId)
    return notice && notice.id > (state.noticeAfter[item.itemNo] ?? 0) ? notice : undefined
  }

  /** 서버의 최신 카드로 다시 그림 (실패하면 지금 화면 그대로) */
  async function reload(actionId: string) {
    try {
      const fresh = await agentApi.getAction(actionId)
      const state = cards.value[actionId]
      if (state) {
        state.card = fresh
        watchExecuting(actionId)
      }
    } catch (e) {
      // 실패하면 지금 화면 그대로. 실행 중이던 카드는 잠시 뒤 다시 확인 (없는 카드·남의 카드는 그만)
      if (!GIVE_UP_ON.includes((e as ApiError).code)) {
        watchExecuting(actionId)
      }
    }
  }

  async function run(
    actionId: string,
    kind: NonNullable<CardState['pending']>,
    /** 이번에 실행하는 항목 (알림 기준점을 새로 잡음) */
    itemNos: number[],
    call: () => Promise<ActionResult | ActionCard['status']>,
  ): Promise<FollowUp | null> {
    const state = cards.value[actionId]
    if (!state || state.pending !== null) {
      return null
    }
    state.pending = kind
    state.error = null
    const lastId = useNotificationsStore().lastId
    for (const itemNo of itemNos) {
      state.noticeAfter[itemNo] = lastId
    }
    try {
      const result = await call()
      if (typeof result === 'string') {
        state.card.status = result
      } else {
        apply(state.card, result)
        watchNotices(actionId)
        return result.followUp ?? null
      }
    } catch (e) {
      await onFailure(state, e as ApiError)
    } finally {
      state.pending = null
    }
    return null
  }

  async function onFailure(state: CardState, e: ApiError) {
    if (e.code === 'ACTION_EXPIRED') {
      state.card.status = 'EXPIRED'
      state.error = '시간이 지나 다시 요청해 주세요.'
      return
    }
    state.error = e.message
    if (RELOAD_ON.includes(e.code)) {
      await reload(state.card.actionId)
    }
  }

  /** 결과 알림이 아직 안 온(또는 중간 알림만 온) 항목. 다시 받을 기준 id 의 최솟값, 없으면 null */
  function waitingSince(state: CardState): number | null {
    if (!ORDER_ACTIONS.includes(state.card.actionType)) {
      return null
    }
    const waiting = state.card.items.filter((item) => {
      if (item.status !== 'DONE') {
        return false
      }
      const notice = noticeFor(state, item)
      return !notice || INTERIM_EVENTS.includes(notice.eventType)
    })
    if (waiting.length === 0) {
      return null
    }
    return Math.min(...waiting.map((item) => state.noticeAfter[item.itemNo] ?? 0))
  }

  /** 실행 뒤 정해진 시점마다 결과 알림이 다 왔는지 보고, 덜 왔으면 목록 API 로 보완 */
  function watchNotices(actionId: string) {
    for (const delay of NOTICE_CHECKS_MS) {
      const timer = setTimeout(() => {
        noticeTimers.delete(timer)
        const state = cards.value[actionId]
        const since = state ? waitingSince(state) : null
        if (since !== null) {
          void useNotificationsStore().refreshFrom(since)
        }
      }, delay)
      noticeTimers.add(timer)
    }
  }

  /** 다른 탭에서 실행 중인 카드: 끝날 때까지 주기적으로 다시 받음 */
  function watchExecuting(actionId: string) {
    const state = cards.value[actionId]
    if (!state || state.card.status !== 'EXECUTING' || pollTimers.has(actionId)) {
      return
    }
    pollTimers.set(
      actionId,
      setTimeout(async () => {
        pollTimers.delete(actionId)
        if (cards.value[actionId]?.pending === null) {
          await reload(actionId)
        } else {
          watchExecuting(actionId)
        }
      }, POLL_MS),
    )
  }

  /** 로그아웃 때 비움 */
  function reset() {
    pollTimers.forEach((timer) => clearTimeout(timer))
    pollTimers.clear()
    noticeTimers.forEach((timer) => clearTimeout(timer))
    noticeTimers.clear()
    sources.clear()
    cards.value = {}
  }

  return { cards, track, get, confirm, reject, retryFailed, expire, noticeFor, reset }
})

function copy(card: ActionCard): ActionCard {
  return { ...card, items: card.items.map((item) => ({ ...item })), basis: [...card.basis] }
}

/** confirm·retry-failed 응답을 카드에 반영 (응답에는 카드의 모든 항목이 itemNo 순으로 옴) */
function apply(card: ActionCard, result: ActionResult) {
  card.status = result.status
  for (const r of result.items) {
    const item = card.items.find((i) => i.itemNo === r.itemNo)
    if (item) {
      item.status = r.status
      item.resultRef = r.resultRef ?? undefined
      item.errorCode = r.errorCode ?? undefined
      item.errorMessage = r.errorMessage ?? undefined
    }
  }
}
