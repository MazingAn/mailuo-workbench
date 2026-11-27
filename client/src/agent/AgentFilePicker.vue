<script setup lang="ts">
import { ref } from 'vue'
import { Paperclip } from '@element-plus/icons-vue'
import { Plus } from 'lucide-vue-next'
import { ElButton } from 'element-plus'

const props = defineProps<{ disabled: boolean; accept: string; primary?: boolean; iconOnly?: boolean }>()
const emit = defineEmits<{ select: [file: File] }>()
const picker = ref<HTMLInputElement>()

function selected(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file && !props.disabled) emit('select', file)
}

</script>

<template>
  <input ref="picker" type="file" :accept="accept" hidden @change="selected" />
  <ElButton :class="iconOnly ? 'mw-icon-button contract-attachment-button' : 'admin-action'" :icon="iconOnly ? Plus : Paperclip" :type="primary ? 'primary' : 'default'" :text="!primary"
    :aria-label="iconOnly ? '添加合同附件' : '添加合同'" :title="iconOnly ? '选择这份合同的原件' : undefined"
    :disabled="disabled" @click="picker?.click()"><template v-if="!iconOnly">添加合同</template></ElButton>
</template>
