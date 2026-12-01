import { defineStore } from 'pinia'
import { ref } from 'vue'
import { authApi, userApi } from '../api'
import { USER_LOGIN_FLAG_KEY } from '../http'
import type { LoginResult, MeProfile } from '@/shared/types'

/** 登录态：凭证是后端写的 HttpOnly Cookie，前端只在 localStorage 记一个"已登录"标记，资料按需拉取 /users/me */
export const useAuthStore = defineStore('auth', () => {
  const loggedIn = ref(localStorage.getItem(USER_LOGIN_FLAG_KEY) === '1')
  const me = ref<MeProfile | null>(null)

  function applyLogin(_res: LoginResult) {
    loggedIn.value = true
    localStorage.setItem(USER_LOGIN_FLAG_KEY, '1')
    me.value = null
  }

  /** 同一时刻只发一个 /users/me：App 和页面同时调用时共用同一个请求 */
  let pending: Promise<MeProfile | null> | null = null
  function fetchMe(): Promise<MeProfile | null> {
    if (!loggedIn.value) return Promise.resolve(null)
    pending ??= userApi.me({ silent: true })
      .then((r) => (me.value = r))
      .catch(() => { clear(); return null })
      .finally(() => { pending = null })
    return pending
  }

  async function logout() {
    try { await authApi.logout() } finally { clear() }
  }

  function clear() {
    loggedIn.value = false
    me.value = null
    localStorage.removeItem(USER_LOGIN_FLAG_KEY)
  }

  return { me, loggedIn, applyLogin, fetchMe, logout, clear }
})
