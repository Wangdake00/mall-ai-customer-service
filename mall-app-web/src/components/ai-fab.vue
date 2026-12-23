<template>
  <view class="ai-fab" :style="{ bottom: bottom }" hover-class="ai-fab--hover" @click="handleOpen">
    <text class="ai-fab__badge">AI</text>
    <text class="ai-fab__label">客服</text>
  </view>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    /** 悬浮按钮距底部距离，便于在带 tabbar / 底部操作栏的页面避让 */
    bottom?: string
  }>(),
  {
    bottom: 'calc(140rpx + env(safe-area-inset-bottom))',
  },
)

const handleOpen = () => {
  uni.navigateTo({ url: '/pages/ai/chat' })
}
</script>

<style lang="scss" scoped>
.ai-fab {
  position: fixed;
  right: 24rpx;
  z-index: 96;
  width: 104rpx;
  height: 104rpx;
  border-radius: 52rpx;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  border: 4rpx solid rgba(255, 255, 255, 0.92);
  background: linear-gradient(135deg, #fa436a 0%, #ff7b54 100%);
  box-shadow: 0 10rpx 26rpx rgba(250, 67, 106, 0.38);

  &--hover {
    transform: scale(0.94);
    opacity: 0.92;
  }

  &__badge {
    font-size: 32rpx;
    font-weight: 700;
    line-height: 36rpx;
    color: #fff;
    letter-spacing: 1rpx;
  }

  &__label {
    margin-top: 2rpx;
    font-size: 20rpx;
    line-height: 24rpx;
    color: rgba(255, 255, 255, 0.92);
  }
}
</style>
