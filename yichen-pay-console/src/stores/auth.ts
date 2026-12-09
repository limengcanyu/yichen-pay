import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import * as consoleApi from '@/api/console'
import type { ConsoleUser } from '@/api/types'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<ConsoleUser | null>(null)
  const checked = ref(false)

  const isAdmin = computed(() => user.value?.platformAdmin === true)

  async function fetchMe(force = false): Promise<ConsoleUser | null> {
    if (checked.value && !force) {
      return user.value
    }
    try {
      user.value = await consoleApi.fetchMe()
    } catch {
      user.value = null
    } finally {
      checked.value = true
    }
    return user.value
  }

  async function login(username: string, password: string): Promise<ConsoleUser> {
    const current = await consoleApi.login(username, password)
    user.value = current
    checked.value = true
    return current
  }

  async function logout(): Promise<void> {
    try {
      await consoleApi.logout()
    } finally {
      clear()
    }
  }

  function clear(): void {
    user.value = null
    checked.value = false
  }

  return { user, checked, isAdmin, fetchMe, login, logout, clear }
})
