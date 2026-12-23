<template>
  <view class="svc-page">
    <!-- 顶部客服导航 -->
    <view class="svc-header">
      <view class="svc-header__bar">
        <view class="svc-header__back" hover-class="svc-header__back--hover" @click="goBack">
          <text class="yticon icon-zuojiantou-up"></text>
        </view>
        <view class="svc-header__center">
          <text class="svc-header__title">Mall 商城客服</text>
          <view class="svc-header__status">
            <view class="svc-header__dot"></view>
            <text>在线 · 通常立即回复</text>
          </view>
        </view>
        <view class="svc-header__new" hover-class="svc-header__new--hover" @click="handleNewSession">
          <text>新会话</text>
        </view>
      </view>
    </view>

    <!-- 会话首页 -->
    <view v-if="messages.length === 0" class="svc-home">
      <view class="svc-home__card">
        <view class="svc-home__profile">
          <view class="svc-avatar svc-avatar--lg">
            <text>M</text>
          </view>
          <view class="svc-home__profile-text">
            <text class="svc-home__greeting">
              {{ memberNickname ? `${memberNickname}，您好` : '您好，欢迎来到 Mall 商城' }}
            </text>
            <text class="svc-home__desc">
              我是客服小M，可以帮您查询订单、推荐商品，也能解答退换货、优惠券和活动规则。
            </text>
          </view>
        </view>
        <view class="svc-home__meta">
          <view class="svc-online">
            <view class="svc-online__dot"></view>
            <text>当前在线 · 通常立即回复</text>
          </view>
          <text class="svc-home__hours">服务时间 09:00-22:00</text>
        </view>
      </view>

      <view class="svc-block">
        <text class="svc-block__title">猜你想问</text>
        <view class="svc-quick">
          <view
            v-for="item in quickEntries"
            :key="item.label"
            class="svc-quick__item"
            hover-class="svc-quick__item--hover"
            @click="handleQuickAsk(item.question)"
          >
            <view class="svc-quick__icon">
              <text v-if="item.icon" class="yticon" :class="item.icon"></text>
              <text v-else class="svc-quick__glyph">{{ item.glyph }}</text>
            </view>
            <text class="svc-quick__label">{{ item.label }}</text>
          </view>
        </view>
      </view>

      <view class="svc-block">
        <text class="svc-block__title">常见问题</text>
        <view class="svc-faq">
          <view
            v-for="q in faqQuestions"
            :key="q"
            class="svc-faq__item"
            hover-class="svc-faq__item--hover"
            @click="handleQuickAsk(q)"
          >
            <text class="svc-faq__text">{{ q }}</text>
            <text class="svc-faq__arrow yticon icon-you"></text>
          </view>
        </view>
      </view>

      <view class="svc-tip">
        <text class="svc-tip__title">温馨提示</text>
        <text class="svc-tip__text">
          人工客服较忙时可直接留言，我会为您记录工单并转交人工处理。商品价格、库存与订单状态请以页面实际展示为准。
        </text>
      </view>
    </view>

    <!-- 消息列表 -->
    <view v-else class="svc-thread">
      <view
        v-for="msg in messages"
        :key="msg.id"
        class="svc-msg"
        :class="msg.role === 'user' ? 'svc-msg--user' : 'svc-msg--bot'"
      >
        <!-- 客服消息 -->
        <template v-if="msg.role === 'bot'">
          <view class="svc-avatar">
            <text>M</text>
          </view>
          <view class="svc-msg__body">
            <view class="svc-msg__meta">
              <text class="svc-msg__name">客服小M</text>
              <text class="svc-msg__tag">官方客服</text>
              <text class="svc-msg__time">{{ msg.time }}</text>
            </view>

            <!-- 登录引导 -->
            <view v-if="msg.loginRequired" class="login-card">
              <text class="login-card__title">请先登录账号</text>
              <text class="login-card__desc">{{ msg.content || '查询订单、售后进度需要先登录。' }}</text>
              <view class="login-card__btn" hover-class="login-card__btn--hover" @click="handleGoLogin">
                <text>立即登录</text>
              </view>
              <text class="login-card__tip">登录后回到本页即可继续，当前会话会保留</text>
            </view>

            <template v-else>
              <!-- 文本气泡 -->
              <view
                v-if="msg.content || msg.streaming || msg.error"
                class="svc-bubble"
                :class="{ 'svc-bubble--error': msg.error }"
              >
                <view v-if="msg.content" class="svc-bubble__content">
                  <text class="svc-bubble__text">{{ msg.content }}</text>
                  <view v-if="msg.streaming" class="svc-cursor"></view>
                </view>
                <view v-else class="svc-typing">
                  <view class="svc-typing__dots">
                    <view class="svc-typing__dot"></view>
                    <view class="svc-typing__dot"></view>
                    <view class="svc-typing__dot"></view>
                  </view>
                  <text class="svc-typing__text">客服正在输入</text>
                </view>
              </view>
              <text v-if="msg.notice" class="svc-msg__notice">{{ msg.notice }}</text>

              <!-- 商品卡片 -->
              <view v-if="msg.cards && msg.cards.length > 0" class="svc-products">
                <text class="svc-products__title">为您推荐</text>
                <view v-for="card in msg.cards" :key="card.productId" class="prod-card">
                  <view class="prod-card__main" @click="goProduct(card)">
                    <image class="prod-card__img" :src="card.image" mode="aspectFill"></image>
                    <view class="prod-card__info">
                      <text class="prod-card__title">{{ card.title }}</text>
                      <text v-if="card.subTitle" class="prod-card__sub">{{ card.subTitle }}</text>
                      <view class="prod-card__price-row">
                        <text class="prod-card__price">¥{{ card.price }}</text>
                        <text v-if="card.originalPrice" class="prod-card__origin">¥{{ card.originalPrice }}</text>
                        <text v-if="card.stockHint" class="prod-card__stock">{{ card.stockHint }}</text>
                      </view>
                      <view
                        v-if="(card.tags && card.tags.length) || (card.coupons && card.coupons.length)"
                        class="prod-card__chips"
                      >
                        <text v-for="tag in card.tags || []" :key="tag" class="prod-chip">{{ tag }}</text>
                        <text
                          v-for="(coupon, idx) in card.coupons || []"
                          :key="`${coupon.name}-${idx}`"
                          class="prod-chip prod-chip--coupon"
                        >
                          {{ coupon.name }} 满{{ coupon.minPoint }}减{{ coupon.amount }}
                        </text>
                      </view>
                    </view>
                  </view>
                  <view v-if="card.reason" class="prod-card__reason">
                    <text class="prod-card__reason-label">客服推荐</text>
                    <text class="prod-card__reason-text">{{ card.reason }}</text>
                  </view>
                  <view class="prod-card__foot">
                    <text class="prod-card__disclaimer">
                      {{ card.disclaimer || '价格与库存以商品详情页为准' }}
                    </text>
                    <view class="prod-card__btn" hover-class="prod-card__btn--hover" @click="goProduct(card)">
                      <text>{{ card.cta || '查看商品' }}</text>
                    </view>
                  </view>
                </view>
              </view>

              <!-- 转人工工单 -->
              <view v-if="msg.ticket" class="ticket-card">
                <view class="ticket-card__head">
                  <view class="ticket-card__title-row">
                    <text class="ticket-card__title">服务工单</text>
                    <text class="ticket-card__badge">{{ ticketStatusLabel(msg.ticket.status) }}</text>
                  </view>
                  <text class="ticket-card__sub">
                    {{ msg.ticket.reused ? '已关联当前会话的工单' : '已为您转交人工客服处理' }}
                  </text>
                </view>
                <view class="ticket-card__rows">
                  <view class="ticket-card__row">
                    <text class="ticket-card__k">工单编号</text>
                    <text class="ticket-card__v ticket-card__v--mono">{{ msg.ticket.ticket_id }}</text>
                  </view>
                  <view v-if="msg.ticket.eta" class="ticket-card__row">
                    <text class="ticket-card__k">回复时效</text>
                    <text class="ticket-card__v">{{ msg.ticket.eta }}</text>
                  </view>
                  <view class="ticket-card__row">
                    <text class="ticket-card__k">处理状态</text>
                    <text class="ticket-card__v">{{ ticketStatusLabel(msg.ticket.status) }}</text>
                  </view>
                </view>
                <view class="ticket-card__actions">
                  <view
                    class="ticket-card__copy"
                    hover-class="ticket-card__copy--hover"
                    @click="copyTicket(msg.ticket)"
                  >
                    <text>复制工单号</text>
                  </view>
                </view>
              </view>
            </template>
          </view>
        </template>

        <!-- 用户消息 -->
        <template v-else>
          <view class="svc-msg__user">
            <view class="svc-bubble svc-bubble--user">
              <text class="svc-bubble__text">{{ msg.content }}</text>
            </view>
            <text class="svc-msg__time svc-msg__time--user">{{ msg.time }}</text>
          </view>
        </template>
      </view>
    </view>

    <!-- 底部输入区 -->
    <view class="svc-composer">
      <view class="svc-composer__bar">
        <view class="svc-composer__input-box">
          <input
            v-model="inputText"
            class="svc-composer__input"
            type="text"
            :maxlength="500"
            :disabled="sending"
            placeholder="请描述您的问题，例如：帮我查订单"
            placeholder-class="svc-composer__placeholder"
            confirm-type="send"
            @confirm="handleSend"
          />
          <view v-if="inputText" class="svc-composer__clear" @click="inputText = ''">
            <text>×</text>
          </view>
        </view>
        <view
          class="svc-composer__send"
          :class="{ 'svc-composer__send--disabled': sending || !inputText.trim() }"
          hover-class="svc-composer__send--hover"
          @click="handleSend"
        >
          <text v-if="!sending">发送</text>
          <view v-else class="svc-spinner"></view>
        </view>
      </view>
      <text class="svc-composer__foot">本服务由智能客服提供 · {{ disclosure }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores/member'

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
  time: string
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

const memberStore = useMemberStore()
const memberNickname = computed(
  () => memberStore.memberInfo?.nickname || memberStore.memberInfo?.username || '',
)

const quickEntries: Array<{ label: string; icon?: string; glyph?: string; question: string }> = [
  { label: '查询订单', icon: 'icon-daifukuan', question: '帮我查一下我的订单' },
  { label: '商品推荐', icon: 'icon-hot', question: '推荐一款手机' },
  { label: '优惠券', glyph: '券', question: '优惠券怎么用' },
  { label: '退换货', icon: 'icon-shouhoutuikuan', question: '如何申请退货' },
]

const faqQuestions = [
  '订单未支付多久会自动取消？',
  '发货后多久自动确认收货？',
  '优惠券的使用门槛是什么？',
  '哪些退货原因可以选择？',
]

const messages = ref<ChatMessage[]>([])
const inputText = ref('')
const sending = ref(false)
const sessionId = ref('')
const disclosure = ref('内容由 AI 生成，仅供参考')

let msgSeq = 0
let abortCtrl: AbortController | null = null
let scrollTimer: ReturnType<typeof setTimeout> | null = null

const pad = (n: number) => (n < 10 ? `0${n}` : `${n}`)
const formatTime = (date = new Date()) => `${pad(date.getHours())}:${pad(date.getMinutes())}`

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
  pushMessage({ id: ++msgSeq, role: 'user', content: text, time: formatTime() })
}

const pushBotPlaceholder = (): ChatMessage => {
  const bot: ChatMessage = {
    id: ++msgSeq,
    role: 'bot',
    content: '',
    time: formatTime(),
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

const ticketStatusLabel = (status?: string) => {
  const raw = (status || '').toUpperCase()
  if (!raw || raw === 'OPEN' || raw === 'PENDING') return '待处理'
  if (raw === 'PROCESSING' || raw === 'IN_PROGRESS') return '处理中'
  if (raw === 'CLOSED' || raw === 'RESOLVED' || raw === 'DONE') return '已完成'
  return status || '待处理'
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
      msg.content = data.message || '客服服务暂时不可用，请稍后再试。'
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
  uni.showToast({ title: '已开启新会话', icon: 'none' })
}

const goBack = () => {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.switchTab({ url: '/pages/index/index' })
  }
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
.svc-page {
  min-height: 100vh;
  padding-bottom: calc(190rpx + env(safe-area-inset-bottom));
  background: #f2f3f5;
  font-size: 28rpx;
  color: #1f2329;
}

/* 顶部客服导航 */
.svc-header {
  position: sticky;
  top: 0;
  z-index: 20;
  padding-top: var(--status-bar-height);
  background: #fff;
  border-bottom: 1rpx solid #eceef2;

  &__bar {
    display: flex;
    align-items: center;
    height: 100rpx;
    padding: 0 20rpx;
  }

  &__back {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 72rpx;
    height: 72rpx;
    border-radius: 50%;
    font-size: 40rpx;
    color: #1f2329;

    &--hover {
      background: rgba(17, 24, 39, 0.06);
    }
  }

  &__center {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
  }

  &__title {
    font-size: 32rpx;
    font-weight: 600;
    line-height: 42rpx;
    color: #1f2329;
  }

  &__status {
    display: flex;
    align-items: center;
    margin-top: 2rpx;
    font-size: 20rpx;
    line-height: 28rpx;
    color: #8a9099;
  }

  &__dot {
    width: 12rpx;
    height: 12rpx;
    margin-right: 8rpx;
    border-radius: 50%;
    background: #38c172;
    box-shadow: 0 0 0 4rpx rgba(56, 193, 114, 0.16);
  }

  &__new {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    height: 56rpx;
    padding: 0 22rpx;
    border-radius: 28rpx;
    font-size: 24rpx;
    color: #fa436a;
    background: #fff1f3;

    &--hover {
      opacity: 0.75;
    }
  }
}

/* 会话首页 */
.svc-home {
  padding: 24rpx;

  &__card {
    padding: 32rpx 28rpx 24rpx;
    border-radius: 28rpx;
    background: #fff;
    box-shadow: 0 8rpx 28rpx rgba(17, 24, 39, 0.05);
  }

  &__profile {
    display: flex;
    align-items: flex-start;
  }

  &__profile-text {
    flex: 1;
    min-width: 0;
    margin-left: 24rpx;
  }

  &__greeting {
    display: block;
    font-size: 32rpx;
    font-weight: 600;
    line-height: 44rpx;
    color: #1f2329;
  }

  &__desc {
    display: block;
    margin-top: 10rpx;
    font-size: 25rpx;
    line-height: 38rpx;
    color: #6b7280;
  }

  &__meta {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 28rpx;
    padding-top: 22rpx;
    border-top: 1rpx solid #f0f2f5;
  }

  &__hours {
    font-size: 22rpx;
    color: #9a9fa8;
  }
}

.svc-avatar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  font-size: 28rpx;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
  box-shadow: 0 6rpx 16rpx rgba(250, 67, 106, 0.24);

  &--lg {
    width: 96rpx;
    height: 96rpx;
    font-size: 40rpx;
    border-radius: 32rpx;
  }
}

.svc-online {
  display: flex;
  align-items: center;
  font-size: 22rpx;
  color: #38a169;

  &__dot {
    width: 12rpx;
    height: 12rpx;
    margin-right: 8rpx;
    border-radius: 50%;
    background: #38c172;
  }
}

.svc-block {
  margin-top: 32rpx;

  &__title {
    display: block;
    margin-bottom: 16rpx;
    padding-left: 4rpx;
    font-size: 26rpx;
    font-weight: 600;
    color: #4b5563;
  }
}

.svc-quick {
  display: flex;
  gap: 16rpx;

  &__item {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: 24rpx 8rpx 20rpx;
    border-radius: 24rpx;
    background: #fff;
    box-shadow: 0 6rpx 18rpx rgba(17, 24, 39, 0.04);
    transition: all 0.15s;

    &--hover {
      background: #fff7f8;
      transform: translateY(-2rpx);
    }
  }

  &__icon {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 72rpx;
    height: 72rpx;
    border-radius: 24rpx;
    font-size: 36rpx;
    color: #fa436a;
    background: #fff1f3;
  }

  &__glyph {
    font-size: 34rpx;
    font-weight: 600;
    line-height: 1;
  }

  &__label {
    margin-top: 14rpx;
    font-size: 24rpx;
    color: #374151;
  }
}

.svc-faq {
  border-radius: 24rpx;
  background: #fff;
  overflow: hidden;
  box-shadow: 0 6rpx 18rpx rgba(17, 24, 39, 0.04);

  &__item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 26rpx 28rpx;
    border-bottom: 1rpx solid #f2f3f5;

    &:last-child {
      border-bottom: none;
    }

    &--hover {
      background: #fafafa;
    }
  }

  &__text {
    flex: 1;
    padding-right: 16rpx;
    font-size: 26rpx;
    line-height: 38rpx;
    color: #374151;
  }

  &__arrow {
    flex-shrink: 0;
    font-size: 24rpx;
    color: #c0c4cc;
  }
}

.svc-tip {
  margin-top: 32rpx;
  padding: 24rpx;
  border-radius: 24rpx;
  background: #f8f9fb;
  border: 1rpx solid #eceef2;

  &__title {
    display: block;
    margin-bottom: 8rpx;
    font-size: 24rpx;
    font-weight: 600;
    color: #6b7280;
  }

  &__text {
    display: block;
    font-size: 22rpx;
    line-height: 36rpx;
    color: #9a9fa8;
  }
}

/* 消息列表 */
.svc-thread {
  padding: 24rpx 24rpx 12rpx;
}

.svc-msg {
  display: flex;
  align-items: flex-start;
  margin-bottom: 32rpx;

  &--user {
    justify-content: flex-end;
  }

  &__body {
    flex: 1;
    min-width: 0;
    margin-left: 16rpx;
    display: flex;
    flex-direction: column;
    align-items: flex-start;
  }

  &__meta {
    display: flex;
    align-items: center;
    margin-bottom: 8rpx;
    padding-left: 4rpx;
  }

  &__name {
    font-size: 23rpx;
    font-weight: 600;
    color: #4b5563;
  }

  &__tag {
    margin-left: 10rpx;
    padding: 2rpx 10rpx;
    border-radius: 8rpx;
    font-size: 18rpx;
    line-height: 26rpx;
    color: #fa436a;
    background: #fff1f3;
  }

  &__time {
    margin-left: 12rpx;
    font-size: 20rpx;
    color: #b0b5bd;

    &--user {
      display: block;
      margin: 6rpx 4rpx 0 0;
      text-align: right;
    }
  }

  &__user {
    display: flex;
    flex-direction: column;
    align-items: flex-end;
    max-width: 78%;
  }

  &__notice {
    margin-top: 8rpx;
    padding-left: 4rpx;
    font-size: 22rpx;
    color: #9a9fa8;
  }
}

.svc-bubble {
  max-width: 100%;
  padding: 20rpx 24rpx;
  border-radius: 10rpx 24rpx 24rpx 24rpx;
  background: #fff;
  color: #1f2329;
  box-shadow: 0 4rpx 14rpx rgba(17, 24, 39, 0.04);

  &--user {
    border-radius: 24rpx 10rpx 24rpx 24rpx;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
    color: #fff;
    box-shadow: 0 8rpx 20rpx rgba(250, 67, 106, 0.22);
  }

  &--error {
    background: #fff5f5;
    color: #b42318;
    border: 1rpx solid #ffd6dc;
  }

  &__content {
    word-break: break-word;
  }

  &__text {
    white-space: pre-wrap;
    word-break: break-word;
    font-size: 28rpx;
    line-height: 1.65;
  }
}

.svc-cursor {
  display: inline-block;
  width: 4rpx;
  height: 28rpx;
  margin-left: 6rpx;
  vertical-align: -4rpx;
  border-radius: 2rpx;
  background: #fa436a;
  animation: svc-blink 1s steps(2, start) infinite;
}

.svc-typing {
  display: flex;
  align-items: center;
  height: 36rpx;

  &__dots {
    display: flex;
    align-items: center;
  }

  &__dot {
    width: 10rpx;
    height: 10rpx;
    margin-right: 8rpx;
    border-radius: 50%;
    background: #c3c8d0;
    animation: svc-bounce 1.2s infinite ease-in-out;

    &:nth-child(2) {
      animation-delay: 0.15s;
    }

    &:nth-child(3) {
      margin-right: 0;
      animation-delay: 0.3s;
    }
  }

  &__text {
    margin-left: 14rpx;
    font-size: 22rpx;
    color: #9a9fa8;
  }
}

/* 商品卡片 */
.svc-products {
  width: 100%;
  margin-top: 16rpx;

  &__title {
    display: block;
    margin-bottom: 12rpx;
    padding-left: 4rpx;
    font-size: 23rpx;
    font-weight: 600;
    color: #6b7280;
  }
}

.prod-card {
  width: 100%;
  box-sizing: border-box;
  margin-bottom: 16rpx;
  padding: 20rpx;
  border-radius: 24rpx;
  background: #fff;
  box-shadow: 0 6rpx 20rpx rgba(17, 24, 39, 0.05);

  &__main {
    display: flex;
    align-items: flex-start;
  }

  &__img {
    flex-shrink: 0;
    width: 164rpx;
    height: 164rpx;
    margin-right: 20rpx;
    border-radius: 16rpx;
    background: #f2f3f5;
  }

  &__info {
    flex: 1;
    min-width: 0;
  }

  &__title {
    display: -webkit-box;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    overflow: hidden;
    font-size: 27rpx;
    font-weight: 600;
    line-height: 38rpx;
    color: #1f2329;
  }

  &__sub {
    display: block;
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
    margin-top: 10rpx;
  }

  &__price {
    font-size: 34rpx;
    font-weight: 700;
    line-height: 40rpx;
    color: #fa436a;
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
    color: #38a169;
  }

  &__chips {
    display: flex;
    flex-wrap: wrap;
    gap: 8rpx;
    margin-top: 10rpx;
  }

  &__reason {
    display: flex;
    align-items: flex-start;
    margin-top: 16rpx;
    padding: 14rpx 16rpx;
    border-radius: 14rpx;
    background: #f7f8fa;
  }

  &__reason-label {
    flex-shrink: 0;
    margin-right: 12rpx;
    padding: 2rpx 10rpx;
    border-radius: 8rpx;
    font-size: 20rpx;
    line-height: 30rpx;
    color: #fa436a;
    background: #fff1f3;
  }

  &__reason-text {
    flex: 1;
    font-size: 23rpx;
    line-height: 34rpx;
    color: #6b7280;
  }

  &__foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 16rpx;
  }

  &__disclaimer {
    flex: 1;
    padding-right: 16rpx;
    font-size: 20rpx;
    line-height: 28rpx;
    color: #a0a6b0;
  }

  &__btn {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    height: 60rpx;
    padding: 0 28rpx;
    border-radius: 30rpx;
    font-size: 24rpx;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);

    &--hover {
      opacity: 0.85;
    }
  }
}

.prod-chip {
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
.ticket-card {
  width: 100%;
  box-sizing: border-box;
  margin-top: 16rpx;
  padding: 24rpx;
  border-radius: 24rpx;
  background: #fff;
  box-shadow: 0 6rpx 20rpx rgba(17, 24, 39, 0.05);

  &__head {
    margin-bottom: 16rpx;
  }

  &__title-row {
    display: flex;
    align-items: center;
  }

  &__title {
    font-size: 28rpx;
    font-weight: 600;
    color: #1f2329;
  }

  &__badge {
    margin-left: 12rpx;
    padding: 2rpx 12rpx;
    border-radius: 8rpx;
    font-size: 20rpx;
    line-height: 30rpx;
    color: #b7791f;
    background: #fef6e7;
  }

  &__sub {
    display: block;
    margin-top: 6rpx;
    font-size: 22rpx;
    color: #8a9099;
  }

  &__rows {
    padding: 8rpx 18rpx;
    border-radius: 16rpx;
    background: #f8f9fb;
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

    &--mono {
      font-family: ui-monospace, Menlo, Consolas, monospace;
      font-size: 21rpx;
    }
  }

  &__actions {
    display: flex;
    justify-content: flex-end;
    margin-top: 16rpx;
  }

  &__copy {
    padding: 10rpx 26rpx;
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
.login-card {
  width: 100%;
  box-sizing: border-box;
  padding: 28rpx;
  border-radius: 24rpx;
  background: #fff;
  box-shadow: 0 6rpx 20rpx rgba(17, 24, 39, 0.05);

  &__title {
    display: block;
    font-size: 28rpx;
    font-weight: 600;
    color: #1f2329;
  }

  &__desc {
    display: block;
    margin-top: 10rpx;
    font-size: 25rpx;
    line-height: 38rpx;
    color: #6b7280;
  }

  &__btn {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 100%;
    height: 76rpx;
    margin-top: 24rpx;
    border-radius: 38rpx;
    font-size: 27rpx;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);

    &--hover {
      opacity: 0.88;
    }
  }

  &__tip {
    display: block;
    margin-top: 12rpx;
    font-size: 21rpx;
    color: #9a9fa8;
    text-align: center;
  }
}

/* 底部输入区 */
.svc-composer {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 30;
  padding: 16rpx 24rpx calc(12rpx + env(safe-area-inset-bottom));
  background: #fff;
  border-top: 1rpx solid #eceef2;
  box-shadow: 0 -6rpx 20rpx rgba(17, 24, 39, 0.04);

  &__bar {
    display: flex;
    align-items: center;
  }

  &__input-box {
    flex: 1;
    display: flex;
    align-items: center;
    height: 78rpx;
    padding: 0 24rpx;
    border-radius: 39rpx;
    background: #f3f4f6;
  }

  &__input {
    flex: 1;
    height: 78rpx;
    font-size: 27rpx;
    color: #1f2329;
  }

  &__placeholder {
    color: #a0a6b0;
    font-size: 26rpx;
  }

  &__clear {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 40rpx;
    height: 40rpx;
    margin-left: 10rpx;
    border-radius: 50%;
    font-size: 28rpx;
    color: #fff;
    background: #c9ced6;
  }

  &__send {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 120rpx;
    height: 78rpx;
    margin-left: 16rpx;
    border-radius: 39rpx;
    font-size: 27rpx;
    font-weight: 600;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);

    &--disabled {
      opacity: 0.45;
    }

    &--hover {
      opacity: 0.85;
    }
  }

  &__foot {
    display: block;
    margin-top: 10rpx;
    font-size: 19rpx;
    line-height: 26rpx;
    color: #b0b5bd;
    text-align: center;
  }
}

.svc-spinner {
  width: 26rpx;
  height: 26rpx;
  border-radius: 50%;
  border: 4rpx solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  animation: svc-spin 0.8s linear infinite;
}

@keyframes svc-blink {
  0%,
  50% {
    opacity: 1;
  }
  51%,
  100% {
    opacity: 0;
  }
}

@keyframes svc-bounce {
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

@keyframes svc-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
