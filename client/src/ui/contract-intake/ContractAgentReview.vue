<script setup lang="ts">
import { ref, toRaw } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElButton, ElForm } from 'element-plus'
import type { IntakeContent } from '../../api/contract-intake'
import ContractMaterialFields from './ContractMaterialFields.vue'

const props = defineProps<{ content: IntakeContent; disabled: boolean }>()
const emit = defineEmits<{ close: []; apply: [content: IntakeContent] }>()
const material = ref(structuredClone(toRaw(props.content)))
</script>

<template>
  <section class="chat-result-section" aria-label="修改合同条款">
    <h4>修改合同条款</h4>
    <ElForm class="admin-form intake-form" label-position="top" :disabled="disabled" @submit.prevent="emit('apply', toRaw(material))">
      <div class="agent-review-content">
        <ContractMaterialFields v-model="material" :require-summary="false" details-only />
      </div>
      <footer class="admin-form-actions">
        <ElButton class="admin-action" @click="emit('close')">取消</ElButton>
        <ElButton type="primary" class="admin-action" native-type="submit" :icon="Check">应用修改</ElButton>
      </footer>
    </ElForm>
  </section>
</template>

<style scoped>
.agent-review-content { display: grid; gap: 10px; min-height: 0; }
</style>

