<script setup lang="ts">
import { ref } from 'vue'
import { ElButton } from 'element-plus'
import { downloadOfficeReceipt } from '../../application/office-requests'
import { errorMessage } from '../../api/workstation'
const props = defineProps<{ approvalId: string }>()
const downloading = ref(false)
const error = ref('')
async function download() {
  if (downloading.value) return
  downloading.value = true
  error.value = ''
  try { await downloadOfficeReceipt(props.approvalId) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { downloading.value = false }
}
</script>
<template>
  <ElButton :loading="downloading" @click="download">下载报销凭据</ElButton>
  <span v-if="error" role="alert">{{ error }}</span>
</template>
