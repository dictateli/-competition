<template>
  <div class="login-shell">

    <div class="box">


      <div class="auth-tabs"><button type="button" :class="{ active: !registering }" :disabled="busy" @click="registering = false; error = ''">登录</button><button type="button" :class="{ active: registering }" :disabled="busy" @click="registering = true; error = ''">注册</button></div><form id="login-form" @submit.prevent="onSubmit">
        <div class="input-box">
          <label for="account">账号</label>
          <input id="account" v-model="account" type="text" autocomplete="username" required />
        </div>
        <div class="input-box">
          <label for="password">密码</label>
          <input id="password" v-model="password" type="password" :autocomplete="registering ? 'new-password' : 'current-password'" :minlength="registering ? 6 : undefined" required />
        </div>
        <div v-if="registering" class="input-box"><label for="confirm">确认密码</label><input id="confirm" v-model="confirmPassword" type="password" autocomplete="new-password" required /></div><div class="bth-box">
          <button type="submit" :disabled="busy">{{ busy ? '正在处理…' : (registering ? '注册并进入工作台' : '登录') }}</button>
        </div>
        <p v-if="error" class="login-error">{{ error }}</p>
        <p v-else-if="hint" class="login-hint">{{ hint }}</p>
        <button v-if="offlineAvailable" type="button" class="offline-link" @click="goOffline">先进入离线演示</button>
      </form>
    </div>
    <p class="login-foot">合流 AI · 把散落的工作汇成清晰的工作流</p>
  </div>
</template>

<script lang="ts">
import { defineComponent, ref } from 'vue';

export default defineComponent({
  name: 'LoginPage',
  setup() {
    const registering = ref(false);
    const confirmPassword = ref('');
    const account = ref('');
    const password = ref('');
    const busy = ref(false);
    const error = ref('');
    const hint = ref('');

    const params = new URLSearchParams(window.location.search);
    const inferredApiBase = window.location.protocol === 'http:' || window.location.protocol === 'https:'
      ? '/api/v1'
      : '';
    const apiBase = (params.get('api') || (window as any).HELIU_API_BASE || inferredApiBase).replace(/\/+$/, '');

    const offlineAvailable = !apiBase || params.get('offline') === '1';
    if (!apiBase) hint.value = '当前未连接后端，可直接进入离线演示';

    function targetApp(): string {
      return 'app.html' + (apiBase ? ('?api=' + encodeURIComponent(apiBase)) : '');
    }

    function goOffline() {
      window.location.href = targetApp();
    }

    async function onSubmit() {
      error.value = '';
      if (registering.value && password.value !== confirmPassword.value) { error.value = '两次输入的密码不一致'; return; }
      if (registering.value && !apiBase) { error.value = '注册需要连接后端服务'; return; }
      if (!apiBase || !window.fetch) {
        window.location.href = targetApp();
        return;
      }
      busy.value = true;
      try {
        const resp = await fetch(apiBase + (registering.value ? '/auth/register' : '/auth/login'), {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ username: account.value, password: password.value })
        });
        const payload = await resp.json().catch(() => null);
        if (resp.ok && payload && payload.success && payload.data && payload.data.token) {
          try { sessionStorage.setItem('heliu_token', payload.data.token); } catch (e) {}
          window.location.href = targetApp();
          return;
        }
        error.value = (payload && payload.message) || ('登录失败 HTTP ' + resp.status);
        busy.value = false;
      } catch (e: any) {
        error.value = '无法连接后端：' + (e && e.message ? e.message : '网络错误');
        busy.value = false;
      }
    }

    return { registering, confirmPassword, account, password, busy, error, hint, offlineAvailable, onSubmit, goOffline };
  }
});
</script>

