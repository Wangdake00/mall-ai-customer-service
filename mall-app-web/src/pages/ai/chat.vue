<template>
  <view class="ai-page">
    <!-- 顶部状态条 -->
    <view class="ai-topbar">
      <view class="ai-topbar__left">
        <view class="ai-online-dot"></view>
        <text class="ai-topbar__title">AI 客服</text>
      </view>
      <view class="ai-topbar__new" hover-class="ai-topbar__new--hover" @click="handleNewSession">
        <text>新对话</text>
      </view>
    </view>
    <view class="ai-disclosure">
      <text>{{ disclosure }}</text>
    </view>

    <!-- 空会话欢迎区 -->
    <view v-if="messages.length === 0" class="ai-welcome">
      <view class="ai-welcome__avatar">AI</view>
      <text class="ai-welcome__title">你好，我是 Mall 商城 AI 客服</text>
      <text class="ai-welcome__desc">可以帮你推荐商品、查询订单，也能解答退换货、优惠券和活动规则。</text>
      <view class="ai-quick">
        <view
          v-for="q in quickQuestions"
          :key="q"
          class="ai-quick__item"
          hover-class="ai-quick__item--hover"
          @click="handleQuickAsk(q)"
        >
          <text>{{ q }}</text>
        </view>
      </view>
      <text class="ai-welcome__tip">回答由 AI 生成，商品价格、库存与订单信息请以页面展示为准</text>
    </view>

    <!-- 消息列表 -->
    <view v-if="messages.length > 0" class="ai-messages">
      <view
        v-for="msg in messages"
        :key="msg.id"
        class="ai-msg"
        :class="msg.role === 'user' ? 'ai-msg--user' : 'ai-msg--bot'"
      >
        <view v-if="msg.role === 'bot'" class="ai-avatar">AI</view>

        <view class="ai-msg__main">
          <!-- 用户消息 -->
          <view v-if="msg.role === 'user'" class="ai-bubble ai-bubble--user">
            <text class="ai-bubble__text">{{ msg.content }}</text>
          </view>

          <!-- 客服消息 -->
          <template v-else>
            <view v-if="msg.loginRequired" class="ai-login-card">
              <text class="ai-login-card__text">{{ msg.content || '这个问题需要登录后才能查询。' }}</text>
              <button class="ai-login-card__btn" @click="handleGoLogin">去登录</button>
              <text class="ai-login-card__tip">登录后会话会保留，不用重新提问</text>
            </view>
            <template v-else>
              <view
                v-if="msg.content || msg.streaming || msg.error"
                class="ai-bubble ai-bubble--bot"
                :class="{ 'ai-bubble--error': msg.error }"
              >
                <view v-if="msg.content" class="ai-bubble__content">
                  <text class="ai-bubble__text">{{ msg.content }}</text>
                  <view v-if="msg.streaming" class="ai-cursor"></view>
                </view>
                <view v-else-if="msg.streaming" class="ai-typing">
                  <view class="ai-typing__dot"></view>
                  <view class="ai-typing__dot"></view>
                  <view class="ai-typing__dot"></view>
                </view>
              </view>
              <text v-if="msg.notice" class="ai-notice">{{ msg.notice }}</text>

              <!-- 商品卡片 -->
              <view v-if="msg.cards && msg.cards.length > 0" class="ai-cards">
                <view v-for="card in msg.cards" :key="card.productId" class="ai-card">
                  <view class="ai-card__main" @click="goProduct(card)">
                    <image class="ai-card__img" :src="card.image" mode="aspectFill"></image>
                    <view class="ai-card__info">
                      <text class="ai-card__title">{{ card.title }}</text>
                      <text v-if="card.subTitle" class="ai-card__sub">{{ card.subTitle }}</text>
                      <view class="ai-card__price-row">
                        <text class="ai-card__price">¥{{ card.price }}</text>
                        <text v-if="card.originalPrice" class="ai-card__origin">¥{{ card.originalPrice }}</text>
                        <text v-if="card.stockHint" class="ai-card__stock">{{ card.stockHint }}</text>
                      </view>
                      <view
                        v-if="(card.tags && card.tags.length) || (card.coupons && card.coupons.length)"
                        class="ai-card__chips"
                      >
                        <text v-for="tag in card.tags || []" :key="tag" class="ai-chip">{{ tag }}</text>
                        <text
                          v-for="(coupon, idx) in card.coupons || []"
                          :key="`${coupon.name}-${idx}`"
                          class="ai-chip ai-chip--coupon"
                        >
                          {{ coupon.name }} 满{{ coupon.minPoint }}减{{ coupon.amount }}
                        </text>
                      </view>
                    </view>
                  </view>
                  <text v-if="card.reason" class="ai-card__reason">推荐理由：{{ card.reason }}</text>
                  <button class="ai-card__cta" @click="goProduct(card)">{{ card.cta || '查看商品' }}</button>
                  <text class="ai-card__foot">{{ card.disclaimer || '价格与库存以商品详情页为准' }}</text>
                </view>
              </view>

              <!-- 转人工留言工单 -->
              <view v-if="msg.ticket" class="ai-ticket">
                <view class="ai-ticket__head">
                  <view class="ai-ticket__icon">!</view>
                  <view class="ai-ticket__head-text">
                    <text class="ai-ticket__title">已为你记录留言工单</text>
                    <text class="ai-ticket__sub">
                      {{ msg.ticket.reused ? '沿用当前会话已有工单' : '客服将按留言顺序处理' }}
                    </text>
                  </view>
                </view>
                <view class="ai-ticket__row">
                  <text class="ai-ticket__k">工单号</text>
                  <text class="ai-ticket__v ai-mono">{{ msg.ticket.ticket_id }}</text>
                </view>
                <view v-if="msg.ticket.eta" class="ai-ticket__row">
                  <text class="ai-ticket__k">回复时效</text>
                  <text class="ai-ticket__v">{{ msg.ticket.eta }}</text>
                </view>
                <view class="ai-ticket__row">
                  <text class="ai-ticket__k">当前状态</text>
                  <text class="ai-ticket__v">{{ msg.ticket.status || 'OPEN' }}</text>
                </view>
                <view class="ai-ticket__actions">
                  <view class="ai-ticket__copy" hover-class="ai-ticket__copy--hover" @click="copyTicket(msg.ticket)">
                    复制工单号
                  </view>
                </view>
              </view>
            </template>
          </template>
        </view>
      </view>
    </view>

    <!-- 底部输入区 -->
    <view class="ai-inputbar">
      <view class="ai-inputbar__inner">
        <input
          v-model="inputText"
          class="ai-input"
          type="text"
          :maxlength="500"
          :disabled="sending"
          placeholder="问问商品、订单或售后问题"
          placeholder-class="ai-input__placeholder"
          confirm-type="send"
          @confirm="handleSend"
        />
        <view
          class="ai-send"
          :class="{ 'ai-send--disabled': sending || !inputText.trim() }"
          hover-class="ai-send--hover"
          @click="handleSend"
        >
          <text v-if="!sending">发送</text>
          <view v-else class="ai-send__spinner"></view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'

interface AiCoupon {
  name: string
  amount: string
  minPoint: string
  endTime?: string
}

interface ProductCard {
  productId: number
  title: string
  image?: string
  price?: string
  originalPrice?: string | null
  subTitle?: string
  stockHint?: string
  tags?: string[]
  coupons?: AiCoupon[]
  couponHint?: string
  deeplink?: string
  cta?: string
  reason?: string
  disclaimer?: string
  source?: string
}

interface HandoffTicket {
  ticket_id: string
  eta?: string
  query_url?: string
  status?: string
  reused?: boolean
}

interface ChatMessage {
  id: number
  role: 'user' | 'bot'
  content: string
  streaming?: boolean
  cards?: ProductCard[]
  ticket?: HandoffTicket
  loginRequired?: boolean
  error?: boolean
  notice?: string
}

interface SseEvent {
  event: string
  data: Record<string, any>
}

const AI_BASE = (import.meta.env.VITE_AI_API_BASE_URL || '').replace(/\/+$/, '')
const SESSION_STORAGE_KEY = 'ai_session_id'

const quickQuestions = ['推荐一款手机', '怎么查询我的订单', '优惠券怎么用', '如何申请退货']

const messages = ref<ChatMessage[]>([])
const inputText = ref('')
const sending = ref(false)
const sessionId = ref('')
const disclosure = ref('内容由 AI 生成，仅供参考')

let msgSeq = 0
let abortCtrl: AbortController | null = null
let scrollTimer: ReturnType<typeof setTimeout> | null = null

const generateSessionId = () => {
  return `h5_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`
}

const getToken = (): string => {
  const token = uni.getStorageSync('token')
  return typeof token === 'string' ? token : ''
}

const scrollToBottom = () => {
  if (scrollTimer) return
  scrollTimer = setTimeout(() => {
    scrollTimer = null
    uni.pageScrollTo({ scrollTop: 999999, duration: 0 })
  }, 50)
}

const pushMessage = (message: ChatMessage) => {
  messages.value.push(message)
  scrollToBottom()
}

const findBot = (botId: number) => {
  return messages.value.find((m) => m.id === botId && m.role === 'bot')
}

const pushUserMessage = (text: string) => {
  pushMessage({ id: ++msgSeq, role: 'user', content: text })
}

const pushBotPlaceholder = (): ChatMessage => {
  const bot: ChatMessage = {
    id: ++msgSeq,
    role: 'bot',
    content: '',
    streaming: true,
    cards: [],
  }
  messages.value.push(bot)
  scrollToBottom()
  return bot
}

const syncSession = (data: Record<string, any>) => {
  if (typeof data.sessionId === 'string' && data.sessionId) {
    sessionId.value = data.sessionId
    uni.setStorageSync(SESSION_STORAGE_KEY, sessionId.value)
  }
  if (typeof data.aiDisclosure === 'string' && data.aiDisclosure) {
    disclosure.value = data.aiDisclosure
  }
}

const handleSseEvent = (evt: SseEvent, botId: number) => {
  const msg = findBot(botId)
  if (!msg) return
  const data = evt.data || {}
  syncSession(data)

  switch (evt.event) {
    case 'message_delta':
      msg.streaming = true
      msg.content += typeof data.delta === 'string' ? data.delta : ''
      break
    case 'message':
      msg.content = typeof data.answer === 'string' && data.answer ? data.answer : msg.content
      msg.streaming = false
      if (Array.isArray(data.cards) && data.cards.length > 0) {
        msg.cards = data.cards as ProductCard[]
      }
      break
    case 'product_card':
      if (data && typeof data.productId === 'number') {
        const card = data as unknown as ProductCard
        if (!msg.cards) msg.cards = []
        if (!msg.cards.some((c) => c.productId === card.productId)) {
          msg.cards.push(card)
        }
      }
      break
    case 'handoff':
      if (data.ticket_id) {
        msg.ticket = {
          ticket_id: data.ticket_id,
          eta: data.eta,
          query_url: data.query_url,
          status: data.status,
          reused: !!data.reused,
        }
      }
      break
    case 'login_required':
      msg.loginRequired = true
      msg.content = data.message || '这个问题需要登录后才能查询。'
      msg.streaming = false
      break
    case 'error':
      msg.error = true
      msg.streaming = false
      msg.content = data.message || '服务开小差了，请稍后再试。'
      break
    case 'done':
      msg.streaming = false
      break
    default:
      break
  }
  scrollToBottom()
}

const parseSseEvent = (raw: string): SseEvent => {
  let event = 'message'
  let rawData = ''
  raw.split(/\r?\n/).forEach((line) => {
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      rawData += line.slice(5).trim()
    }
  })
  let data: Record<string, any> = {}
  if (rawData) {
    try {
      data = JSON.parse(rawData)
    } catch {
      data = { raw: rawData }
    }
  }
  return { event, data }
}

/**
 * 调用 POST /mall-ai/chat/stream（需要登录态）。
 * 返回 HTTP 状态码，401 时由上层降级到匿名 JSON 接口。
 */
const streamChat = async (text: string, token: string, botId: number): Promise<number> => {
  abortCtrl = new AbortController()
  const resp = await fetch(`${AI_BASE}/mall-ai/chat/stream`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: token,
    },
    body: JSON.stringify({ message: text, sessionId: sessionId.value }),
    signal: abortCtrl.signal,
  })
  if (!resp.ok || !resp.body) {
    if (resp.status === 401) return 401
    let message = `请求失败（HTTP ${resp.status}）`
    try {
      const body = await resp.json()
      if (body && body.message) message = body.message
    } catch {
      // 忽略非 JSON 响应体
    }
    throw new Error(message)
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  while (true) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    let boundary = buffer.match(/\r?\n\r?\n/)
    while (boundary && boundary.index !== undefined) {
      const raw = buffer.slice(0, boundary.index)
      buffer = buffer.slice(boundary.index + boundary[0].length)
      if (raw.trim()) {
        handleSseEvent(parseSseEvent(raw), botId)
      }
      boundary = buffer.match(/\r?\n\r?\n/)
    }
  }
  if (buffer.trim()) {
    handleSseEvent(parseSseEvent(buffer), botId)
  }
  return resp.status
}

/**
 * 调用 POST /mall-ai/chat（匿名 JSON，也用于未登录/SSE 不可用时降级）。
 * 响应为 CommonResult<{ event, answer, cards?, sessionId, aiDisclosure }>。
 */
const requestJsonChat = (text: string, botId: number): Promise<void> => {
  const token = getToken()
  return new Promise<void>((resolve, reject) => {
    const header: Record<string, string> = { 'Content-Type': 'application/json' }
    if (token) header.Authorization = token
    uni.request({
      url: `${AI_BASE}/mall-ai/chat`,
      method: 'POST',
      header,
      timeout: 30000,
      data: { message: text, sessionId: sessionId.value },
      success: (res) => {
        const body = res.data as any
        if (res.statusCode >= 200 && res.statusCode < 300 && body && body.code === 200 && body.data) {
          const data = body.data
          const msg = findBot(botId)
          if (msg) {
            syncSession(data)
            if (data.event === 'login_required') {
              msg.loginRequired = true
              msg.content = data.message || '这个问题需要登录后才能查询。'
            } else {
              msg.content = data.answer || ''
              if (Array.isArray(data.cards)) msg.cards = data.cards
            }
            msg.streaming = false
          }
          scrollToBottom()
          resolve()
          return
        }
        reject(new Error((body && body.message) || `请求失败（HTTP ${res.statusCode}）`))
      },
      fail: (err) => {
        reject(new Error((err as any)?.errMsg || '网络异常，请稍后重试'))
      },
    })
  })
}

const failBot = (botId: number, message: string) => {
  const bot = findBot(botId)
  if (!bot) return
  bot.streaming = false
  if (bot.content) {
    bot.notice = '回答中断，请重试'
  } else {
    bot.error = true
    bot.content = message
  }
  scrollToBottom()
}

const handleSend = async () => {
  const text = inputText.value.trim()
  if (!text || sending.value) return
  inputText.value = ''
  pushUserMessage(text)
  const bot = pushBotPlaceholder()
  sending.value = true
  try {
    const token = getToken()
    if (token) {
      const status = await streamChat(text, token, bot.id)
      if (status === 401) {
        uni.showToast({ title: '登录状态已失效，请重新登录', icon: 'none' })
        await requestJsonChat(text, bot.id)
      }
    } else {
      await requestJsonChat(text, bot.id)
    }
  } catch (err: any) {
    if (err?.name !== 'AbortError') {
      failBot(bot.id, err?.message || '网络异常，请稍后重试')
    }
  } finally {
    const latest = findBot(bot.id)
    if (latest) latest.streaming = false
    sending.value = false
    abortCtrl = null
    scrollToBottom()
  }
}

const handleQuickAsk = (question: string) => {
  if (sending.value) return
  inputText.value = question
  handleSend()
}

const handleNewSession = () => {
  if (sending.value && abortCtrl) {
    abortCtrl.abort()
  }
  sending.value = false
  messages.value = []
  inputText.value = ''
  sessionId.value = generateSessionId()
  uni.setStorageSync(SESSION_STORAGE_KEY, sessionId.value)
  uni.showToast({ title: '已开启新对话', icon: 'none' })
}

const goProduct = (card: ProductCard) => {
  const deeplink = card.deeplink
  const url =
    deeplink && /^\/pages\/product\/product\?id=\d+$/.test(deeplink)
      ? deeplink
      : `/pages/product/product?id=${card.productId}`
  uni.navigateTo({ url })
}

const handleGoLogin = () => {
  uni.navigateTo({ url: '/pages/public/login' })
}

const copyTicket = (ticket: HandoffTicket) => {
  if (!ticket?.ticket_id) return
  uni.setClipboardData({
    data: ticket.ticket_id,
    success: () => {
      uni.showToast({ title: '工单号已复制', icon: 'none' })
    },
  })
}

onLoad(() => {
  const saved = uni.getStorageSync(SESSION_STORAGE_KEY)
  sessionId.value = typeof saved === 'string' && saved ? saved : generateSessionId()
  uni.setStorageSync(SESSION_STORAGE_KEY, sessionId.value)
})

onUnload(() => {
  if (abortCtrl) abortCtrl.abort()
  if (scrollTimer) {
    clearTimeout(scrollTimer)
    scrollTimer = null
  }
})
</script>

<style lang="scss" scoped>
.ai-page {
  min-height: 100vh;
  box-sizing: border-box;
  padding-bottom: calc(168rpx + env(safe-area-inset-bottom));
  background: #f5f6f8;
  font-size: 28rpx;
  color: #1f2329;
}

/* 顶部状态条 */
.ai-topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 92rpx;
  padding: 0 28rpx;
  background: rgba(255, 255, 255, 0.96);
  border-bottom: 1rpx solid #eef0f3;
  backdrop-filter: blur(12px);

  &__left {
    display: flex;
    align-items: center;
  }

  &__title {
    font-size: 30rpx;
    font-weight: 600;
    color: #1f2329;
  }

  &__new {
    display: flex;
    align-items: center;
    height: 56rpx;
    padding: 0 24rpx;
    border-radius: 28rpx;
    font-size: 24rpx;
    color: #fa436a;
    background: #fff1f3;

    &--hover {
      opacity: 0.75;
    }
  }
}

.ai-online-dot {
  width: 14rpx;
  height: 14rpx;
  margin-right: 12rpx;
  border-radius: 50%;
  background: #34c759;
  box-shadow: 0 0 0 6rpx rgba(52, 199, 89, 0.14);
}

.ai-disclosure {
  padding: 14rpx 28rpx 0;
  font-size: 22rpx;
  line-height: 32rpx;
  color: #9a9fa8;
}

/* 欢迎区 */
.ai-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 88rpx 48rpx 40rpx;
  text-align: center;

  &__avatar {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 128rpx;
    height: 128rpx;
    margin-bottom: 28rpx;
    border-radius: 40rpx;
    font-size: 48rpx;
    font-weight: 700;
    color: #fff;
    letter-spacing: 2rpx;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
    box-shadow: 0 16rpx 36rpx rgba(250, 67, 106, 0.28);
  }

  &__title {
    font-size: 36rpx;
    font-weight: 600;
    line-height: 50rpx;
    color: #1f2329;
  }

  &__desc {
    margin-top: 16rpx;
    font-size: 26rpx;
    line-height: 40rpx;
    color: #6b7280;
  }

  &__tip {
    margin-top: 36rpx;
    font-size: 22rpx;
    line-height: 32rpx;
    color: #a0a6b0;
  }
}

.ai-quick {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 16rpx;
  margin-top: 44rpx;

  &__item {
    padding: 16rpx 26rpx;
    border-radius: 36rpx;
    font-size: 26rpx;
    color: #374151;
    background: #fff;
    border: 1rpx solid #eceef2;
    box-shadow: 0 4rpx 12rpx rgba(17, 24, 39, 0.04);

    &--hover {
      border-color: #ffd0d8;
      background: #fff5f6;
      color: #fa436a;
    }
  }
}

/* 消息列表 */
.ai-messages {
  padding: 24rpx 24rpx 12rpx;
}

.ai-msg {
  display: flex;
  align-items: flex-start;
  margin-bottom: 28rpx;

  &--user {
    justify-content: flex-end;

    .ai-msg__main {
      align-items: flex-end;
    }
  }

  &__main {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    max-width: 84%;
  }
}

.ai-avatar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 64rpx;
  height: 64rpx;
  margin-right: 16rpx;
  border-radius: 20rpx;
  font-size: 24rpx;
  font-weight: 700;
  color: #fff;
  letter-spacing: 1rpx;
  background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
}

.ai-bubble {
  padding: 20rpx 24rpx;
  border-radius: 24rpx;
  font-size: 28rpx;
  line-height: 1.62;

  &--bot {
    background: #fff;
    color: #1f2329;
    border: 1rpx solid #eef0f3;
    border-top-left-radius: 8rpx;
    box-shadow: 0 4rpx 14rpx rgba(17, 24, 39, 0.04);
  }

  &--user {
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
    color: #fff;
    border-top-right-radius: 8rpx;
    box-shadow: 0 8rpx 20rpx rgba(250, 67, 106, 0.22);
  }

  &--error {
    border-color: #ffd6dc;
    background: #fff7f8;
    color: #b42318;
  }

  &__content {
    word-break: break-word;
  }

  &__text {
    white-space: pre-wrap;
    word-break: break-word;
  }
}

.ai-cursor {
  display: inline-block;
  width: 4rpx;
  height: 28rpx;
  margin-left: 6rpx;
  vertical-align: -4rpx;
  background: #fa436a;
  border-radius: 2rpx;
  animation: ai-blink 1s steps(2, start) infinite;
}

.ai-typing {
  display: flex;
  align-items: center;
  height: 32rpx;

  &__dot {
    width: 10rpx;
    height: 10rpx;
    margin-right: 10rpx;
    border-radius: 50%;
    background: #c3c8d0;
    animation: ai-bounce 1.2s infinite ease-in-out;

    &:nth-child(2) {
      animation-delay: 0.15s;
    }

    &:nth-child(3) {
      margin-right: 0;
      animation-delay: 0.3s;
    }
  }
}

.ai-notice {
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #9a9fa8;
}

/* 商品卡片 */
.ai-cards {
  width: 100%;
  margin-top: 16rpx;
}

.ai-card {
  width: 100%;
  box-sizing: border-box;
  margin-bottom: 16rpx;
  padding: 20rpx;
  border-radius: 24rpx;
  background: #fff;
  border: 1rpx solid #eef0f3;
  box-shadow: 0 8rpx 24rpx rgba(17, 24, 39, 0.06);

  &__main {
    display: flex;
    align-items: flex-start;
  }

  &__img {
    flex-shrink: 0;
    width: 168rpx;
    height: 168rpx;
    margin-right: 20rpx;
    border-radius: 16rpx;
    background: #f2f3f5;
  }

  &__info {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
  }

  &__title {
    font-size: 28rpx;
    font-weight: 600;
    line-height: 38rpx;
    color: #1f2329;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
  }

  &__sub {
    margin-top: 6rpx;
    font-size: 22rpx;
    line-height: 30rpx;
    color: #8a9099;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__price-row {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    margin-top: 12rpx;
  }

  &__price {
    font-size: 34rpx;
    font-weight: 700;
    color: #fa436a;
    line-height: 40rpx;
  }

  &__origin {
    margin-left: 12rpx;
    font-size: 22rpx;
    color: #a0a6b0;
    text-decoration: line-through;
  }

  &__stock {
    margin-left: 12rpx;
    font-size: 22rpx;
    color: #34a853;
  }

  &__chips {
    display: flex;
    flex-wrap: wrap;
    gap: 8rpx;
    margin-top: 12rpx;
  }

  &__reason {
    display: block;
    margin-top: 16rpx;
    padding: 12rpx 16rpx;
    border-radius: 12rpx;
    font-size: 24rpx;
    line-height: 34rpx;
    color: #6b7280;
    background: #f7f8fa;
  }

  &__cta {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 100%;
    height: 76rpx;
    margin-top: 16rpx;
    padding: 0;
    border-radius: 38rpx;
    font-size: 28rpx;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);

    &::after {
      border: none;
    }
  }

  &__foot {
    display: block;
    margin-top: 12rpx;
    font-size: 20rpx;
    line-height: 28rpx;
    color: #a0a6b0;
    text-align: center;
  }
}

.ai-chip {
  padding: 4rpx 14rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  line-height: 30rpx;
  color: #5b6472;
  background: #f2f4f7;

  &--coupon {
    color: #d92d4f;
    background: #fff1f3;
  }
}

/* 工单卡片 */
.ai-ticket {
  width: 100%;
  box-sizing: border-box;
  margin-top: 16rpx;
  padding: 24rpx;
  border-radius: 24rpx;
  background: #fff;
  border: 1rpx solid #ffe0e6;
  box-shadow: 0 8rpx 24rpx rgba(17, 24, 39, 0.05);

  &__head {
    display: flex;
    align-items: center;
    margin-bottom: 20rpx;
  }

  &__icon {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 56rpx;
    height: 56rpx;
    margin-right: 16rpx;
    border-radius: 50%;
    font-size: 30rpx;
    font-weight: 700;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
  }

  &__head-text {
    display: flex;
    flex-direction: column;
  }

  &__title {
    font-size: 28rpx;
    font-weight: 600;
    color: #1f2329;
  }

  &__sub {
    margin-top: 4rpx;
    font-size: 22rpx;
    color: #8a9099;
  }

  &__row {
    display: flex;
    align-items: flex-start;
    padding: 10rpx 0;
    font-size: 24rpx;
    line-height: 34rpx;
  }

  &__k {
    flex-shrink: 0;
    width: 130rpx;
    color: #8a9099;
  }

  &__v {
    flex: 1;
    word-break: break-all;
    color: #374151;
  }

  &__actions {
    display: flex;
    justify-content: flex-end;
    margin-top: 12rpx;
  }

  &__copy {
    padding: 10rpx 24rpx;
    border-radius: 28rpx;
    font-size: 24rpx;
    color: #fa436a;
    background: #fff1f3;

    &--hover {
      opacity: 0.75;
    }
  }
}

/* 登录引导卡片 */
.ai-login-card {
  display: flex;
  flex-direction: column;
  width: 100%;
  box-sizing: border-box;
  padding: 28rpx;
  border-radius: 24rpx;
  background: #fff;
  border: 1rpx solid #eef0f3;
  box-shadow: 0 8rpx 24rpx rgba(17, 24, 39, 0.05);

  &__text {
    font-size: 28rpx;
    line-height: 44rpx;
    color: #1f2329;
  }

  &__btn {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 100%;
    height: 80rpx;
    margin-top: 24rpx;
    padding: 0;
    border-radius: 40rpx;
    font-size: 28rpx;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);

    &::after {
      border: none;
    }
  }

  &__tip {
    margin-top: 12rpx;
    font-size: 22rpx;
    color: #9a9fa8;
    text-align: center;
  }
}

.ai-mono {
  font-family: ui-monospace, Menlo, Consolas, monospace;
}

/* 底部输入区 */
.ai-inputbar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 30;
  padding: 16rpx 24rpx calc(16rpx + env(safe-area-inset-bottom));
  background: rgba(255, 255, 255, 0.98);
  border-top: 1rpx solid #eef0f3;
  box-shadow: 0 -8rpx 24rpx rgba(17, 24, 39, 0.05);

  &__inner {
    display: flex;
    align-items: center;
  }
}

.ai-input {
  flex: 1;
  height: 80rpx;
  padding: 0 28rpx;
  border-radius: 40rpx;
  font-size: 28rpx;
  color: #1f2329;
  background: #f3f4f6;
}

.ai-input__placeholder {
  color: #a0a6b0;
}

.ai-send {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 128rpx;
  height: 80rpx;
  margin-left: 16rpx;
  border-radius: 40rpx;
  font-size: 28rpx;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
  box-shadow: 0 8rpx 18rpx rgba(250, 67, 106, 0.28);

  &--disabled {
    opacity: 0.45;
    box-shadow: none;
  }

  &--hover {
    opacity: 0.82;
  }

  &__spinner {
    width: 28rpx;
    height: 28rpx;
    border-radius: 50%;
    border: 4rpx solid rgba(255, 255, 255, 0.4);
    border-top-color: #fff;
    animation: ai-spin 0.8s linear infinite;
  }
}

@keyframes ai-blink {
  0%,
  50% {
    opacity: 1;
  }
  51%,
  100% {
    opacity: 0;
  }
}

@keyframes ai-bounce {
  0%,
  80%,
  100% {
    transform: translateY(0);
    opacity: 0.4;
  }
  40% {
    transform: translateY(-8rpx);
    opacity: 1;
  }
}

@keyframes ai-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
