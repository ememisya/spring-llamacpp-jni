<template>
  <div v-click-outside="{ handler: closeDrawer, closeConditional: canClose }">
    <v-navigation-drawer v-model="drawerModel" temporary class="side-drawer">
      <v-sheet elevation="2">
        <slot name="content">
          <v-card>content</v-card>
        </slot>
        <v-divider />
      </v-sheet>
    </v-navigation-drawer>
  </div>
</template>

<script setup lang="ts">
  const drawerModel = defineModel<boolean>('drawer', { required: true })

  function closeDrawer() {
    drawerModel.value = false
  }

  function canClose(event: MouseEvent) {
    const target = event.target
    return (
      drawerModel.value &&
      target instanceof Element &&
      !target.closest('[data-drawer-toggle], .drawer-model-menu')
    )
  }
</script>

<style scoped>
  .side-drawer {
    align-content: normal;
  }
</style>
