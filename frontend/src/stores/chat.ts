import { defineStore } from 'pinia'
import { ref } from 'vue'
import * as agentApi from '@/api/agent'
import type { ActionCard, ApiError, ChatMessage, Conversation, MessageRole } from '@/api/types'
import { sendMessage } from '@/sse/chatStream'
import { newId } from '@/utils/id'
import { createSmoothText } from '@/utils/smoothText'

/** 화면에 그리는 메시지 한 줄. 서버 기록(ChatMessage)에 스트리밍 중 상태를 더함 */
export interface UiMessage {
  /** v-for key. 서버 기록이면 id, 화면에서 만든 것이면 임시 값 */
  key: string
  role: MessageRole
  text: string
  action: ActionCard | null
  /** 실행 중인 도구 (도구 진행 표시) */
  tools: { name: string; label: string }[]
  status: 'done' | 'streaming' | 'failed'
  /** 실패 사유 (서버 message 그대로) */
  error: string | null
  /** 다시 보낼 수 있는 질문이면 그때 쓸 값 (서버가 질문을 저장하지 않은 실패) */
  retry: { text: string; clientMessageId: string } | null
}

/** 질문이 서버에 남지 않은 실패 → 같은 clientMessageId 로 다시 보낼 수 있음 (06 6장) */
const RETRYABLE: ApiError['code'][] = ['LLM_UNAVAILABLE', 'NETWORK_ERROR']

let localKey = 0
const nextKey = () => `local-${++localKey}`

/** 대화 목록, 지금 대화의 메시지, 스트리밍 상태 (10 문서 2장) */
export const useChatStore = defineStore('chat', () => {
  const conversations = ref<Conversation[]>([])
  /** 지금 보고 있는 대화. null 이면 새 대화(첫 질문을 보낼 때 서버에 만듦) */
  const currentId = ref<string | null>(null)
  const messages = ref<UiMessage[]>([])
  /** 기록을 불러오는 중 */
  const loading = ref(false)
  /** 답변을 받는 중 (입력창 잠금) */
  const streaming = ref(false)
  /** 화면 위쪽에 보여 줄 오류 (목록·기록 불러오기 실패 등) */
  const error = ref<string | null>(null)

  let controller: AbortController | null = null
  /** 늦게 도착한 기록 응답이 지금 대화를 덮지 않게 */
  let openSeq = 0

  async function loadConversations() {
    try {
      conversations.value = (await agentApi.listConversations()).content
    } catch (e) {
      error.value = (e as ApiError).message
    }
  }

  /** 새 대화 화면. 서버에는 첫 질문을 보낼 때 만듦 (빈 대화가 목록에 쌓이지 않게) */
  function newConversation() {
    stopStream()
    openSeq++
    currentId.value = null
    messages.value = []
    loading.value = false
    error.value = null
  }

  async function openConversation(conversationId: string) {
    stopStream()
    const seq = ++openSeq
    currentId.value = conversationId
    messages.value = []
    loading.value = true
    error.value = null
    try {
      const history = await agentApi.getMessages(conversationId)
      if (seq === openSeq) {
        messages.value = history.map(fromServer)
      }
    } catch (e) {
      if (seq === openSeq) {
        error.value = (e as ApiError).message
        currentId.value = null
      }
    } finally {
      if (seq === openSeq) {
        loading.value = false
      }
    }
  }

  /** 질문 보내기. 새 대화면 먼저 대화를 만듦 */
  async function send(text: string) {
    const question = text.trim()
    if (!question || streaming.value) {
      return
    }
    messages.value.push(userMessage(question))
    await ask(messages.value.length - 1, question, newId())
  }

  /** 실패한 질문을 같은 clientMessageId 로 다시 보냄 */
  async function retry(message: UiMessage) {
    if (!message.retry || streaming.value) {
      return
    }
    const index = messages.value.indexOf(message)
    if (index < 0) {
      return
    }
    const { text, clientMessageId } = message.retry
    messages.value.splice(index + 1, 1) // 실패한 답변 말풍선
    message.retry = null
    message.status = 'done'
    message.error = null
    await ask(index, text, clientMessageId)
  }

  /** 질문(messages[userIndex])에 대한 답변을 스트리밍 */
  async function ask(userIndex: number, text: string, clientMessageId: string) {
    streaming.value = true
    error.value = null
    const user = messages.value[userIndex]
    messages.value.splice(userIndex + 1, 0, assistantMessage())
    // 반응형 프록시를 잡아야 바꾼 값이 화면에 그려짐
    const answer = messages.value[userIndex + 1]
    const abort = new AbortController()
    controller = abort
    // 몰려 오는 토큰을 고르게 붙임. 다른 이벤트 전에는 flush 로 쌓인 글자를 먼저 내보내 순서를 지킴
    const smooth = createSmoothText((chunk) => {
      answer.text += chunk
    })
    abort.signal.addEventListener('abort', () => smooth.cancel())

    const fail = (e: ApiError) => {
      smooth.flush()
      answer.tools = []
      answer.status = 'failed'
      answer.error = e.message
      if (RETRYABLE.includes(e.code)) {
        user.retry = { text, clientMessageId }
      }
    }

    try {
      const conversationId = currentId.value ?? (await createConversation(abort.signal))
      if (abort.signal.aborted) {
        return
      }
      await sendMessage(
        conversationId,
        { text, clientMessageId },
        {
          onToken(token) {
            smooth.push(token)
          },
          onTool(event) {
            smooth.flush()
            if (event.phase === 'start') {
              answer.tools.push({ name: event.name, label: event.label })
            } else {
              const i = answer.tools.findIndex((t) => t.name === event.name)
              if (i >= 0) {
                answer.tools.splice(i, 1)
              }
            }
          },
          onAction(card) {
            smooth.flush()
            answer.action = card
          },
          onDone() {
            // key 는 바꾸지 않음: 바꾸면 말풍선과 확인 카드를 지웠다가 다시 그려 끝날 때마다 깜빡임
            smooth.flush()
            answer.tools = []
            answer.status = 'done'
          },
          onError(e) {
            if (e.code === 'IDEMPOTENCY_IN_PROGRESS') {
              // 서버가 이미 이 질문을 받음 (끊긴 뒤 다시 보냄 등) → 저장된 기록으로 다시 그림
              void openConversation(conversationId)
              return
            }
            fail(e)
          },
        },
        abort.signal,
      )
      if (!abort.signal.aborted) {
        void loadConversations() // 제목·순서 갱신
      }
    } catch (e) {
      fail(e as ApiError) // 대화 만들기 실패
    } finally {
      if (controller === abort) {
        controller = null
        streaming.value = false
      }
    }
  }

  /** 그사이 다른 대화로 옮겼으면(중단됨) 지금 대화를 바꾸지 않음 */
  async function createConversation(signal: AbortSignal): Promise<string> {
    const created = await agentApi.startConversation()
    if (!signal.aborted) {
      currentId.value = created.conversationId
    }
    return created.conversationId
  }

  /** 다른 대화로 옮기면 받던 답변은 끊음 (서버는 끝까지 받아 저장 → 다시 열면 보임) */
  function stopStream() {
    controller?.abort()
    controller = null
    streaming.value = false
  }

  /** 확인 카드의 후속 제안(followUp)을 채팅에 이어 붙임 (사람 1의 ActionCard 가 부름, 10 문서 8장) */
  function appendAssistant(text: string, card: ActionCard | null = null) {
    messages.value.push({ ...assistantMessage(), text, action: card, status: 'done' })
  }

  /** 로그아웃 때 비움 */
  function reset() {
    newConversation()
    conversations.value = []
  }

  return {
    conversations,
    currentId,
    messages,
    loading,
    streaming,
    error,
    loadConversations,
    newConversation,
    openConversation,
    send,
    retry,
    appendAssistant,
    reset,
  }
})

function fromServer(m: ChatMessage): UiMessage {
  return {
    key: String(m.id),
    role: m.role,
    text: m.text,
    action: m.action ?? null,
    tools: [],
    status: 'done',
    error: null,
    retry: null,
  }
}

function userMessage(text: string): UiMessage {
  return { ...fromServer({ id: 0, role: 'USER', text }), key: nextKey() }
}

function assistantMessage(): UiMessage {
  return {
    ...fromServer({ id: 0, role: 'ASSISTANT', text: '' }),
    key: nextKey(),
    status: 'streaming',
  }
}
