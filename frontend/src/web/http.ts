import { createHttp } from '@/shared/request'

/** 登录标记，值为 '1'；真正的凭证在 HttpOnly Cookie 里 */
export const USER_LOGIN_FLAG_KEY = 'ct_user_logged_in'

export const http = createHttp({
  baseURL: '/api/v1',
  loginFlagKey: USER_LOGIN_FLAG_KEY,
  onUnauthorized: () => {
    // 动态引入避免循环依赖
    import('./router').then(({ default: router }) => {
      const current = router.currentRoute.value
      if (current.name !== 'login') router.replace({ name: 'login', query: { redirect: current.fullPath } })
    })
  },
})
