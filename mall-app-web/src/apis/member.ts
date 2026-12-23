import { http } from '@/utils/http'
import type { LoginResult, MemberInfo, LoginParam, RegisterParam } from '@/types/member'

const formHeader = {
  'content-type': 'application/x-www-form-urlencoded;charset=utf-8',
}

/** 登录 */
export const loginAPI = (data: LoginParam) => {
  return http<LoginResult>({
    method: 'POST',
    url: '/sso/login',
    header: formHeader,
    data,
  })
}

/** 获取用户信息 */
export const getMemberInfoAPI = () => {
  return http<MemberInfo>({
    method: 'GET',
    url: '/sso/info',
  })
}

/** 注册 */
export const registerAPI = (data: RegisterParam) => {
  return http({
    method: 'POST',
    url: '/sso/register',
    header: formHeader,
    data,
  })
}

/** 获取验证码 */
export const getAuthCodeAPI = (telephone: string) => {
  return http<string>({
    method: 'GET',
    url: '/sso/getAuthCode',
    params: { telephone },
  })
}

/** 修改/重置密码（凭手机号 + 验证码） */
export const updatePasswordAPI = (data: {
  telephone: string
  password: string
  authCode: string
}) => {
  return http({
    method: 'POST',
    url: '/sso/updatePassword',
    header: formHeader,
    data,
  })
}

/** 退出登录 */
export const logoutAPI = () => {
  return http({
    method: 'POST',
    url: '/sso/logout',
  })
}
