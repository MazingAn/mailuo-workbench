import { createApp } from 'vue'
import App from './ui/App.vue'
import { restoreSession } from './application/session'
import { router } from './router'
import './ui/theme.css'
import './ui/admin-theme.css'
import './ui/interaction.css'

async function main() {
  try { await restoreSession() } catch { /* The sign-in page can retry the connection. */ }
  createApp(App).use(router).mount('#app')
}

void main()
