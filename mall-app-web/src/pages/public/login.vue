<template>
  <view class="auth-page">
    <view class="auth-nav">
      <view class="auth-nav__back" hover-class="auth-nav__back--hover" @click="navBack">
        <text class="yticon icon-zuojiantou-up"></text>
      </view>
      <text class="auth-nav__title">登录</text>
      <view class="auth-nav__placeholder"></view>
    </view>

    <view class="auth-hero">
      <view class="auth-hero__logo">
        <text>M</text>
      </view>
      <text class="auth-hero__title">欢迎回来</text>
      <text class="auth-hero__sub">登录 Mall 商城，查看订单与专属优惠</text>
    </view>

    <view class="auth-card">
      <view class="auth-field">
        <text class="auth-field__label">账号</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'username' }">
          <input
            v-model="form.username"
            class="auth-field__input"
            type="text"
            :maxlength="20"
            placeholder="请输入用户名"
            placeholder-class="auth-field__placeholder"
            confirm-type="next"
            @focus="focus = 'username'"
            @blur="focus = ''"
          />
          <view
            v-if="form.username"
            class="auth-field__clear"
            hover-class="auth-field__clear--hover"
            @click="form.username = ''"
          >
            <text>×</text>
          </view>
        </view>
      </view>

      <view class="auth-field">
        <text class="auth-field__label">密码</text>
        <view class="auth-field__box" :class="{ 'auth-field__box--focus': focus === 'password' }">
          <input
            v-model="form.password"
            class="auth-field__input"
            type="text"
            :password="!showPassword"
            :maxlength="20"
            placeholder="请输入登录密码"
            placeholder-class="auth-field__placeholder"
            confirm-type="done"
            @focus="focus = 'password'"
            @blur="focus = ''"
            @confirm="handleLogin"
          />
          <view class="auth-field__toggle" @click="showPassword = !showPassword">
            <text>{{ showPassword ? '隐藏' : '显示' }}</text>
          </view>
        </view>
      </view>

      <view class="auth-options">
        <view class="auth-remember" @click="remember = !remember">
          <view class="auth-check" :class="{ 'auth-check--on': remember }">
            <view class="auth-check__dot"></view>
          </view>
          <text>记住账号</text>
        </view>
        <text class="auth-link" @click="goReset">忘记密码？</text>
      </view>

      <view v-if="errorText" class="auth-error">
        <text class="auth-error__icon">!</text>
        <text class="auth-error__text">{{ errorText }}</text>
      </view>

      <button
        class="auth-submit"
        :class="{ 'auth-submit--disabled': submitting }"
        :disabled="submitting"
        @click="handleLogin"
      >
        <text v-if="submitting">登录中...</text>
        <text v-else>登 录</text>
      </button>

      <view class="auth-switch">
        <text class="auth-switch__tip">还没有账号？</text>
        <text class="auth-link auth-link--strong" @click="goRegister">立即注册</text>
      </view>
    </view>

    <view class="auth-agreement">
      <text>登录即表示同意</text>
      <text class="auth-link" @click="showAgreement('service')">《用户服务协议》</text>
      <text>与</text>
      <text class="auth-link" @click="showAgreement('privacy')">《隐私政策》</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { useMemberStore } from '@/stores/member'

const memberStore = useMemberStore()

const form = reactive({
  username: '',
  password: '',
})
const remember = ref(true)
const showPassword = ref(false)
const focus = ref('')
const submitting = ref(false)
const errorText = ref('')

onLoad((options) => {
  const fromQuery = options?.username ? decodeURIComponent(String(options.username)) : ''
  const saved = uni.getStorageSync('saved_username')
  const savedName = typeof saved === 'string' ? saved : ''
  if (fromQuery) {
    form.username = fromQuery
  } else if (savedName) {
    form.username = savedName
  }
  // 兼容旧版本遗留的明文密码缓存
  uni.removeStorageSync('password')
  uni.removeStorageSync('username')
})

const navBack = () => {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.switchTab({ url: '/pages/index/index' })
  }
}

const validate = () => {
  const username = form.username.trim()
  if (!username) {
    errorText.value = '请输入用户名'
    return false
  }
  if (!form.password) {
    errorText.value = '请输入登录密码'
    return false
  }
  return true
}

const resolveError = (err: any) => {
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
  return '登录失败，请稍后重试'
}

const handleLogin = async () => {
  if (submitting.value) return
  errorText.value = ''
  if (!validate()) return

  submitting.value = true
  try {
    await memberStore.memberLogin(form.username.trim(), form.password, remember.value)
    uni.showToast({
      title: '登录成功',
      icon: 'success',
      duration: 800,
    })
    setTimeout(() => {
      const pages = getCurrentPages()
      if (pages.length > 1) {
        uni.navigateBack()
      } else {
        uni.switchTab({ url: '/pages/index/index' })
      }
    }, 500)
  } catch (err) {
    errorText.value = resolveError(err)
  } finally {
    submitting.value = false
  }
}

const goRegister = () => {
  uni.navigateTo({ url: '/pages/public/register' })
}

const goReset = () => {
  uni.navigateTo({ url: '/pages/public/reset-password' })
}

const showAgreement = (type: 'service' | 'privacy') => {
  const isService = type === 'service'
  uni.showModal({
    title: isService ? '用户服务协议' : '隐私政策',
    content: isService
      ? '本演示项目仅用于学习与展示，账号仅用于登录商城、查询订单及使用客服功能，请勿填写真实敏感信息。'
      : '我们仅收集完成登录与订单查询所必需的账号、手机号信息，不会向第三方泄露。演示环境数据仅供功能验证使用。',
    showCancel: false,
    confirmText: '我知道了',
  })
}
</script>

<style lang="scss" scoped>
.auth-page {
  min-height: 100vh;
  padding: calc(var(--status-bar-height) + 16rpx) 40rpx 60rpx;
  background: linear-gradient(180deg, #fff1f3 0%, #f7f8fa 34%, #f7f8fa 100%);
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
  padding: 36rpx 0 44rpx;

  &__logo {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 112rpx;
    height: 112rpx;
    border-radius: 32rpx;
    font-size: 56rpx;
    font-weight: 800;
    color: #fff;
    background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
    box-shadow: 0 16rpx 32rpx rgba(250, 67, 106, 0.26);
  }

  &__title {
    margin-top: 28rpx;
    font-size: 44rpx;
    font-weight: 700;
    letter-spacing: 2rpx;
  }

  &__sub {
    margin-top: 12rpx;
    font-size: 26rpx;
    color: #8a9099;
  }
}

.auth-card {
  padding: 40rpx 32rpx 32rpx;
  border-radius: 32rpx;
  background: #fff;
  box-shadow: 0 16rpx 48rpx rgba(17, 24, 39, 0.06);
}

.auth-field {
  margin-bottom: 32rpx;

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

  &__clear {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 44rpx;
    height: 44rpx;
    margin-left: 12rpx;
    border-radius: 50%;
    font-size: 30rpx;
    color: #fff;
    background: #c9ced6;

    &--hover {
      opacity: 0.75;
    }
  }

  &__toggle {
    flex-shrink: 0;
    margin-left: 16rpx;
    padding: 8rpx 4rpx 8rpx 16rpx;
    font-size: 24rpx;
    color: #fa436a;
  }
}

.auth-options {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: -4rpx;
  margin-bottom: 28rpx;
}

.auth-remember {
  display: flex;
  align-items: center;
  font-size: 24rpx;
  color: #6b7280;
}

.auth-check {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32rpx;
  height: 32rpx;
  margin-right: 12rpx;
  border-radius: 50%;
  border: 2rpx solid #c9ced6;
  background: #fff;
  transition: all 0.15s;

  &__dot {
    width: 16rpx;
    height: 16rpx;
    border-radius: 50%;
    background: transparent;
  }

  &--on {
    border-color: #fa436a;
    background: #fff1f3;

    .auth-check__dot {
      background: #fa436a;
    }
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

.auth-error {
  display: flex;
  align-items: flex-start;
  margin-bottom: 24rpx;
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
  margin: 0;
  padding: 0;
  border-radius: 46rpx;
  font-size: 30rpx;
  font-weight: 600;
  color: #fff;
  letter-spacing: 4rpx;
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

.auth-agreement {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  margin-top: 40rpx;
  font-size: 22rpx;
  line-height: 34rpx;
  color: #a0a6b0;
}
</style>
