import type { ClientMessage, ServerMessage } from '../types/message'

export class WSClient {
  private ws: WebSocket | null = null
  private onMessage: (msg: ServerMessage) => void
  private onStatusChange: (connected: boolean) => void
  private onAuthFailure: () => void
  private reconnectTimer: number | null = null
  private token: string | null = null

  constructor(
    onMessage: (msg: ServerMessage) => void,
    onStatusChange: (connected: boolean) => void,
    onAuthFailure: () => void = () => {},
  ) {
    this.onMessage = onMessage
    this.onStatusChange = onStatusChange
    this.onAuthFailure = onAuthFailure
  }

  connect(token?: string) {
    if (token) {
      this.token = token
    }
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = `${protocol}//${window.location.host}/ws`
    this.ws = new WebSocket(url)

    this.ws.onopen = () => {
      this.onStatusChange(true)
      // 认证帧在 WebSocket 建连后发送，避免 JWT 出现在 URL、代理日志和浏览器历史中。
      if (this.token) {
        this.ws?.send(JSON.stringify({ type: 'auth', content: this.token }))
      }
      if (this.reconnectTimer) {
        clearTimeout(this.reconnectTimer)
        this.reconnectTimer = null
      }
    }

    this.ws.onmessage = (event) => {
      const msg: ServerMessage = JSON.parse(event.data)
      this.onMessage(msg)
    }

    this.ws.onclose = (event) => {
      this.onStatusChange(false)
      if (event.code === 1008) {
        this.token = null
        this.onAuthFailure()
        return
      }
      // 有 token 才自动重连（已登录状态）
      if (this.token) {
        this.reconnectTimer = window.setTimeout(() => this.connect(), 3000)
      }
    }

    // 不在握手期主动 close，交给 onclose 统一处理重连
    this.ws.onerror = () => {
      // noop
    }
  }

  isOpen(): boolean {
    return this.ws?.readyState === WebSocket.OPEN
  }

  send(msg: ClientMessage) {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(msg))
    }
  }

  disconnect() {
    this.token = null
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer)
    }
    this.ws?.close()
  }
}
