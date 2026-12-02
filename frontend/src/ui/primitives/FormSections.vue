<script setup lang="ts">
defineProps<{ label: string; sections: readonly string[] }>()
const selected = defineModel<string>({ required: true })
</script>

<template>
  <nav class="form-sections" :aria-label="label">
    <button v-for="section in sections" :key="section" type="button"
      :aria-pressed="selected === section" @click="selected = section">{{ section }}</button>
  </nav>
</template>

<style scoped>
.form-sections {
  display:flex; flex-wrap:wrap; align-items:center; gap:0 var(--space-4);
  margin:0; padding:0; border-bottom:1px solid var(--line);
}
nav.form-sections > button {
  position:relative; display:inline-flex; align-items:center; min-height:var(--control-height);
  padding:0 2px; border:0; border-radius:0; background:transparent; color:var(--muted);
  font:inherit; line-height:20px; cursor:pointer;
}
nav.form-sections > button[aria-pressed=true] { background:transparent; color:var(--brand); font-weight:600; }
nav.form-sections > button[aria-pressed=true]::after {
  content:""; position:absolute; inset:auto 0 -1px; height:2px; background:currentColor;
}
nav.form-sections > button:focus-visible { outline:2px solid var(--focus-ring); outline-offset:-2px; }
</style>
