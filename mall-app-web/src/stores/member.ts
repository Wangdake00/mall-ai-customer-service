import type { MemberInfo } from '@/types/member'
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { loginAPI, getMemberInfoAPI, logoutAPI } from '@/apis/member'

// 定义会员Store
export const useMemberStore = defineStore(
  'member',
  () => {
    // 会员信息
    const memberInfo = ref<MemberInfo>()

    // 是否已登录
    const hasLogin = computed(() => !!memberInfo.value)

    // 保存会员信息，登录时使用
    const setMemberInfo = (val: MemberInfo) => {
      memberInfo.value = val
    }

    // 清理本地登录态（不发请求）
    const clearLogin = () => {
      memberInfo.value = undefined
      uni.removeStorageSync('token')
    }

    // 会员登录（核心业务逻辑，不包含 UI 交互）
    const memberLogin = async (username: string, password: string, remember = true) => {
      // 1. 调用登录接口获取 token
      const loginRes = await loginAPI({ username, password })
      const loginData = loginRes.data
      const token = `${loginData.tokenHead}${loginData.token}`
      uni.setStorageSync('token', token)

      // 只记住账号，不把明文密码落盘
      if (remember) {
        uni.setStorageSync('saved_username', username)
      } else {
        uni.removeStorageSync('saved_username')
      }
      uni.removeStorageSync('password')
      uni.removeStorageSync('username')

      // 2. 获取用户信息
      const memberRes = await getMemberInfoAPI()

      // 3. 保存用户信息到 Pinia
      setMemberInfo(memberRes.data)
    }

    // 退出登录：先通知后端注销 token，失败也清理本地状态
    const memberLogout = async () => {
      try {
        await logoutAPI()
      } catch {
        // 后端不可用或 token 已失效时仍允许退出
      } finally {
        clearLogin()
      }
    }

    return {
      memberInfo,
      hasLogin,
      setMemberInfo,
      clearLogin,
      memberLogin,
      memberLogout,
    }
  },
  // 持久化会员信息到本地存储
  {
    persist: {
      storage: {
        setItem(key, value) {
          uni.setStorageSync(key, value)
        },
        getItem(key) {
          return uni.getStorageSync(key)
        },
      },
    },
  },
)
