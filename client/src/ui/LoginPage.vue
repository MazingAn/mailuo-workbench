<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput } from 'element-plus'
import { errorMessage } from '../api/workstation'
import { signIn, viewer } from '../application/session'
import { landingRoute } from '../router'
import logo from './logo.svg'

const router = useRouter()
const username = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')

async function login() {
  if (busy.value || !username.value.trim() || !password.value) return
  const loginRoute = router.currentRoute.value
  busy.value = true
  error.value = ''
  try {
    await signIn(username.value, password.value)
    const account = viewer.value
    if (!account || router.currentRoute.value !== loginRoute) return
    const target = await landingRoute(account, loginRoute.query.returnTo)
    // A meeting link or a newer session may have taken over while permissions loaded.
    if (router.currentRoute.value === loginRoute && viewer.value?.employeeId === account.employeeId) {
      await router.replace(target)
    }
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    password.value = ''
    busy.value = false
  }
}
</script>

<template>
  <main class="login-page">
    <section class="login-card admin-theme" aria-labelledby="login-title">
      <div class="login-heading"><img class="brand-mark" :src="logo" alt="" /><h1 id="login-title">登录脉络工作台</h1></div>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <ElForm class="admin-form" label-position="top" @submit.prevent="login">
        <ElFormItem label="工作站账号" for="username"><ElInput id="username" v-model="username" autocomplete="username" :disabled="busy" /></ElFormItem>
        <ElFormItem label="密码" for="password"><ElInput id="password" v-model="password" type="password" autocomplete="current-password" :disabled="busy" /></ElFormItem>
        <ElButton type="primary" native-type="submit" :loading="busy" :disabled="!username.trim() || !password">登录</ElButton>
      </ElForm>
    </section>
  </main>
</template>
