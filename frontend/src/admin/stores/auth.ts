import { defineStore } from 'pinia'
import { ref } from 'vue'
import { ADMIN_LOGIN_FLAG_KEY, authApi } from '../api'
import type { AdminMe } from '../types'

/** 后台登录态 + 权限码（GET /auth/me），菜单和按钮按权限码显示 */
export const useAdminAuth = defineStore('adminAuth', () => {
  // 凭证是后端写的 HttpOnly Cookie，这里只记一个"已登录"标记
  const loggedIn = ref(localStorage.getItem(ADMIN_LOGIN_FLAG_KEY) === '1')
  const me = ref<AdminMe | null>(null)

  async function login(username: string, password: string) {
    await authApi.login(username, password)
    loggedIn.value = true
    localStorage.setItem(ADMIN_LOGIN_FLAG_KEY, '1')
    await fetchMe()
  }

  async function fetchMe() {
    if (!loggedIn.value) return null
    try {
      me.value = await authApi.me()
    } catch {
      clear()
    }
    return me.value
  }

  async function logout() {
    try { await authApi.logout() } finally { clear() }
  }

  function clear() {
    loggedIn.value = false
    me.value = null
    localStorage.removeItem(ADMIN_LOGIN_FLAG_KEY)
  }

  const can = (perm: string) => !!me.value?.permissions.includes(perm)

  return { me, loggedIn, login, fetchMe, logout, clear, can }
})
