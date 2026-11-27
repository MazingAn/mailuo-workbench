<template>
  <section class="admin-page directory-page admin-theme">
    <div class="table-panel admin-panel"><slot /></div>
    <slot name="overlays" />
  </section>
</template>

<style scoped>
.admin-page { display: flex; flex-direction: column; height: 100%; min-width: 0; min-height: 0; gap: var(--space-3); overflow: hidden; }
.table-panel { display: flex; flex: 1 1 0; flex-direction: column; min-width: 0; min-height: 0; overflow: hidden; }
.admin-page :deep(.table-frame) { min-height: 0; }
</style>
