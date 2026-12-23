<template>
  <view class="auth-page">
    <view class="auth-nav">
      <view class="auth-nav__back" hover-class="auth-nav__back--hover" @click="navBack">
        <text class="yticon icon-zuojiantou-up"></text>
      </view>
      <text class="auth-nav__title">注册账号</text>
      <view class="auth-nav__placeholder"></view>
    </view>

    <view class="auth-hero">
      <text class="auth-hero__title">创建 Mall 商城账号</text>
      <text class="auth-hero__sub">注册后即可查询订单、领取优惠券并使用专属客服</text>
    </view>

    <view class="auth-card">
      <view class="auth-field">
        <text class="auth-field__label">用户名</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'username' }">
          <input
            v-model="form.username"
            class="auth-field__input"
            type="text"
            :maxlength="20"
            placeholder="3-20位字母、数字或下划线"
            placeholder-class="auth-field__placeholder"
            @focus="focus = 'username'"
            @blur="focus = ''"
          />
        </view>
      </view>

      <view class="auth-field">
        <text class="auth-field__label">手机号</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'telephone' }">
          <input
            v-model="form.telephone"
            class="auth-field__input"
            type="number"
            :maxlength="11"
            placeholder="请输入11位手机号"
            placeholder-class="auth-field__placeholder"
            @focus="focus = 'telephone'"
            @blur="focus = ''"
          />
        </view>
      </view>

      <view class="auth-field">
        <text class="auth-field__label">验证码</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'authCode' }">
          <input
            v-model="form.authCode"
            class="auth-field__input"
            type="number"
            :maxlength="6"
            placeholder="请输入6位验证码"
            placeholder-class="auth-field__placeholder"
            @focus="focus = 'authCode'"
            @blur="focus = ''"
          />
          <view
            class="auth-code-btn"
            :class="{ 'auth-code-btn--disabled': countdown > 0 || sendingCode }"
            @click="handleGetAuthCode"
          >
            <text v-if="sendingCode">发送中</text>
            <text v-else-if="countdown > 0">{{ countdown }}s 后重发</text>
            <text v-else>获取验证码</text>
          </view>
        </view>
        <view v-if="devCodeHint" class="auth-hint">
          <text>演示环境未接入短信，本次验证码：</text>
          <text class="auth-hint__code" @click="form.authCode = devCodeHint">{{ devCodeHint }}</text>
          <text>（点击填入，正式环境将通过短信发送）</text>
        </view>
      </view>

      <view class="auth-field">
        <text class="auth-field__label">设置密码</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'password' }">
          <input
            v-model="form.password"
            class="auth-field__input"
            type="text"
            :password="!showPassword"
            :maxlength="18"
            placeholder="8-18位字母或数字"
            placeholder-class="auth-field__placeholder"
            @focus="focus = 'password'"
            @blur="focus = ''"
          />
          <view class="auth-field__toggle" @click="showPassword = !showPassword">
            <text>{{ showPassword ? '隐藏' : '显示' }}</text>
          </view>
        </view>
      </view>

      <view class="auth-field auth-field--last">
        <text class="auth-field__label">确认密码</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'confirmPassword' }">
          <input
            v-model="form.confirmPassword"
            class="auth-field__input"
            type="text"
            :password="!showPassword"
            :maxlength="18"
            placeholder="请再次输入密码"
            placeholder-class="auth-field__placeholder"
            @focus="focus = 'confirmPassword'"
            @blur="focus = ''"
            @confirm="handleRegister"
          />
        </view>
      </view>

      <view v-if="errorText" class="auth-error">
        <text class="auth-error__icon">!</text>
        <text class="auth-error__text">{{ errorText }}</text>
      </view>

      <button
        class="auth-submit"
        :class="{ 'auth-submit--disabled': submitting }"
        :disabled="submitting"
        @click="handleRegister"
      >
        <text v-if="submitting">注册中...</text>
        <text v-else>立即注册</text>
      </button>

      <view class="auth-switch">
        <text class="auth-switch__tip">已有账号？</text>
        <text class="auth-link auth-link--strong" @click="goLogin">去登录</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { onUnload } from '@dcloudio/uni-app'
import { registerAPI, getAuthCodeAPI } from '@/apis/member'

const form = reactive({
  username: '',
  telephone: '',
  authCode: '',
  password: '',
  confirmPassword: '',
})
const focus = ref('')
const showPassword = ref(false)
const submitting = ref(false)
const sendingCode = ref(false)
const countdown = ref(0)
const devCodeHint = ref('')
const errorText = ref('')
let countdownTimer: ReturnType<typeof setInterval> | null = null

const navBack = () => {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.redirectTo({ url: '/pages/public/login' })
  }
}

const goLogin = () => {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.redirectTo({ url: '/pages/public/login' })
  }
}

const startCountdown = () => {
  countdown.value = 60
  if (countdownTimer) clearInterval(countdownTimer)
  countdownTimer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      countdown.value = 0
      if (countdownTimer) {
        clearInterval(countdownTimer)
        countdownTimer = null
      }
    }
  }, 1000)
}

const resolveError = (err: any, fallback: string) => {
  const dataMessage = err?.data?.message
  if (typeof dataMessage === 'string' && dataMessage) {
    return dataMessage
  }
  if (err?.errMsg) {
    return '网络异常，请检查网络后重试'
  }
  if (err?.message) {
    return err.message
  }
  return fallback
}

const handleGetAuthCode = async () => {
  if (countdown.value > 0 || sendingCode.value) return
  errorText.value = ''
  if (!form.telephone) {
    errorText.value = '请先输入手机号'
    return
  }
  if (!/^1[3-9]\d{9}$/.test(form.telephone)) {
    errorText.value = '手机号格式不正确'
    return
  }

  sendingCode.value = true
  try {
    const res = await getAuthCodeAPI(form.telephone)
    devCodeHint.value = res.data || ''
    uni.showToast({ title: '验证码已发送', icon: 'none' })
    startCountdown()
  } catch (err) {
    errorText.value = resolveError(err, '获取验证码失败，请稍后重试')
  } finally {
    sendingCode.value = false
  }
}

const validate = () => {
  const { username, telephone, authCode, password, confirmPassword } = form
  if (!/^[a-zA-Z0-9_]{3,20}$/.test(username)) {
    return '用户名需为3-20位字母、数字或下划线'
  }
  if (!/^1[3-9]\d{9}$/.test(telephone)) {
    return '请输入正确的11位手机号'
  }
  if (!/^\d{6}$/.test(authCode)) {
    return '请输入6位数字验证码'
  }
  if (!/^[a-zA-Z0-9]{8,18}$/.test(password)) {
    return '密码需为8-18位字母或数字'
  }
  if (password !== confirmPassword) {
    return '两次输入的密码不一致'
  }
  return ''
}

const handleRegister = async () => {
  if (submitting.value) return
  errorText.value = ''
  const message = validate()
  if (message) {
    errorText.value = message
    return
  }

  submitting.value = true
  try {
    await registerAPI({
      username: form.username.trim(),
      telephone: form.telephone,
      password: form.password,
      authCode: form.authCode,
    })
    uni.showToast({
      title: '注册成功，请登录',
      icon: 'success',
      duration: 1000,
    })
    setTimeout(() => {
      uni.redirectTo({
        url: `/pages/public/login?username=${encodeURIComponent(form.username.trim())}`,
      })
    }, 800)
  } catch (err) {
    errorText.value = resolveError(err, '注册失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

onUnload(() => {
  if (countdownTimer) {
    clearInterval(countdownTimer)
    countdownTimer = null
  }
})
</script>

<style lang="scss" scoped>
.auth-page {
  min-height: 100vh;
  padding: calc(var(--status-bar-height) + 16rpx) 40rpx 60rpx;
  background: linear-gradient(180deg, #fff1f3 0%, #f7f8fa 30%, #f7f8fa 100%);
  color: #1f2329;
}

.auth-nav {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 88rpx;

  &__back {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 72rpx;
    height: 72rpx;
    margin-left: -12rpx;
    border-radius: 50%;
    font-size: 40rpx;
    color: #1f2329;

    &--hover {
      background: rgba(17, 24, 39, 0.06);
    }
  }

  &__title {
    font-size: 32rpx;
    font-weight: 600;
  }

  &__placeholder {
    width: 72rpx;
  }
}

.auth-hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 28rpx 0 40rpx;

  &__title {
    font-size: 42rpx;
    font-weight: 700;
  }

  &__sub {
    margin-top: 12rpx;
    font-size: 24rpx;
    color: #8a9099;
    text-align: center;
  }
}

.auth-card {
  padding: 40rpx 32rpx 32rpx;
  border-radius: 32rpx;
  background: #fff;
  box-shadow: 0 16rpx 48rpx rgba(17, 24, 39, 0.06);
}

.auth-field {
  margin-bottom: 28rpx;

  &--last {
    margin-bottom: 0;
  }

  &__label {
    display: block;
    margin-bottom: 12rpx;
    font-size: 26rpx;
    font-weight: 600;
    color: #4b5563;
  }

  &__box {
    display: flex;
    align-items: center;
    height: 96rpx;
    padding: 0 24rpx;
    border-radius: 20rpx;
    background: #f5f6f8;
    border: 2rpx solid transparent;
    transition: all 0.2s;

    &--focus {
      background: #fff;
      border-color: #fa436a;
      box-shadow: 0 0 0 6rpx rgba(250, 67, 106, 0.08);
    }
  }

  &__input {
    flex: 1;
    height: 96rpx;
    font-size: 30rpx;
    color: #1f2329;
  }

  &__placeholder {
    color: #b3b8c0;
  }

  &__toggle {
    flex-shrink: 0;
    margin-left: 16rpx;
    padding: 8rpx 4rpx 8rpx 16rpx;
    font-size: 24rpx;
    color: #fa436a;
  }
}

.auth-code-btn {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 60rpx;
  margin-left: 16rpx;
  padding: 0 22rpx;
  border-radius: 30rpx;
  font-size: 24rpx;
  font-weight: 500;
  color: #fa436a;
  background: #fff1f3;

  &--disabled {
    color: #a0a6b0;
    background: #f0f1f3;
  }
}

.auth-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  margin-top: 12rpx;
  font-size: 22rpx;
  line-height: 34rpx;
  color: #8a9099;

  &__code {
    margin: 0 8rpx;
    padding: 2rpx 12rpx;
    border-radius: 8rpx;
    font-family: ui-monospace, Menlo, Consolas, monospace;
    font-size: 26rpx;
    font-weight: 700;
    letter-spacing: 2rpx;
    color: #fa436a;
    background: #fff1f3;
  }
}

.auth-error {
  display: flex;
  align-items: flex-start;
  margin-top: 28rpx;
  padding: 16rpx 20rpx;
  border-radius: 16rpx;
  background: #fff5f5;

  &__icon {
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 28rpx;
    height: 28rpx;
    margin: 4rpx 12rpx 0 0;
    border-radius: 50%;
    font-size: 20rpx;
    font-weight: 700;
    color: #fff;
    background: #e5484d;
  }

  &__text {
    flex: 1;
    font-size: 24rpx;
    line-height: 36rpx;
    color: #c0392b;
  }
}

.auth-submit {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 92rpx;
  margin: 36rpx 0 0;
  padding: 0;
  border-radius: 46rpx;
  font-size: 30rpx;
  font-weight: 600;
  color: #fff;
  letter-spacing: 2rpx;
  background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
  box-shadow: 0 12rpx 28rpx rgba(250, 67, 106, 0.28);

  &::after {
    border: none;
  }

  &--disabled {
    opacity: 0.6;
    box-shadow: none;
  }
}

.auth-switch {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-top: 32rpx;

  &__tip {
    font-size: 24rpx;
    color: #8a9099;
  }
}

.auth-link {
  font-size: 24rpx;
  color: #fa436a;

  &--strong {
    margin-left: 6rpx;
    font-weight: 600;
  }
}
</style>
