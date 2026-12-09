import { EventStreamContentType, fetchEventSource } from '@microsoft/fetch-event-source'
import { notifyUnauthorized } from '@/api/http'
import type { ActionCard, ApiError, ChatStreamEvent, SendMessageRequest } from '@/api/types'

/** 도구 진행 이벤트 (06 6장 표: phase=start 에만 label) */
export type ToolEvent = Extract<ChatStreamEvent, { event: 'tool' }>['data']

export interface ChatHandlers {
  onToken(text: string): void
  onTool(event: ToolEvent): void
  onAction(card: ActionCard): void
  onDone(messageId: number): void
  /** 스트림을 열기 전 JSON 에러(400·404·409), SSE error 이벤트, 연결 끊김 모두 여기로 */
  onError(error: ApiError): void
}

/** 화면이 다시 시도하지 않고 멈춰야 하는 오류 (fetch-event-source 는 오류를 던지면 재시도를 멈춤) */
class StreamError extends Error {
  constructor(readonly error: ApiError) {
    super(error.message)
  }
}

const DISCONNECTED: ApiError = {
  code: 'NETWORK_ERROR',
  message: '답변을 받는 중에 연결이 끊겼습니다.',
}

/**
 * 질문 보내기 (POST + SSE, 10 문서 5장). 브라우저 EventSource 는 GET 만 되므로 fetch-event-source 를 씁니다.
 *
 * 끝나면(done·error·중단) 돌아옵니다. signal 로 중단하면 아무 handler 도 부르지 않습니다.
 * 화면이 연결을 끊어도 서버는 답변을 끝까지 받아 저장합니다(08 8.1).
 */
export async function sendMessage(
  conversationId: string,
  request: SendMessageRequest,
  handlers: ChatHandlers,
  signal?: AbortSignal,
): Promise<void> {
  let finished = false
  try {
    await fetchEventSource(
      `/api/agent/conversations/${encodeURIComponent(conversationId)}/messages`,
      {
        method: 'POST',
        credentials: 'include', // 쿠키 인증
        headers: { 'Content-Type': 'application/json', Accept: EventStreamContentType },
        body: JSON.stringify(request),
        signal,
        openWhenHidden: true, // 탭이 가려져도 끊지 않음
        async onopen(response) {
          const type = response.headers.get('content-type') ?? ''
          if (response.ok && type.startsWith(EventStreamContentType)) {
            return
          }
          // 스트림을 열기 전 오류는 일반 JSON 에러 (06 6장)
          if (response.status === 401) {
            notifyUnauthorized()
          }
          throw new StreamError(await readError(response))
        },
        onmessage(message) {
          if (!message.event || finished) {
            return
          }
          const data: unknown = JSON.parse(message.data)
          switch (message.event) {
            case 'token':
              handlers.onToken((data as { text: string }).text)
              break
            case 'tool':
              handlers.onTool(data as ToolEvent)
              break
            case 'action':
              handlers.onAction(data as ActionCard)
              break
            case 'done':
              finished = true
              handlers.onDone((data as { messageId: number }).messageId)
              break
            case 'error':
              finished = true
              handlers.onError(data as ApiError)
              break
          }
        },
        onclose() {
          if (!finished) {
            throw new StreamError(DISCONNECTED) // done 없이 끝남
          }
        },
        onerror(error) {
          throw error // 다시 연결하지 않음 (같은 질문이 두 번 처리되지 않게)
        },
      },
    )
  } catch (error) {
    if (signal?.aborted || finished) {
      return
    }
    handlers.onError(
      error instanceof StreamError
        ? error.error
        : { code: 'NETWORK_ERROR', message: '서버에 연결할 수 없습니다.' },
    )
  }
}

async function readError(response: Response): Promise<ApiError> {
  try {
    const body = (await response.json()) as ApiError
    if (body?.code) {
      return body
    }
  } catch {
    // JSON 이 아님 (Gateway 가 서비스에 연결하지 못함 등)
  }
  return { code: 'NETWORK_ERROR', message: `서버 오류가 발생했습니다. (${response.status})` }
}
