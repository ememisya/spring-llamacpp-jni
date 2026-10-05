<template>
  <v-tooltip
    v-model="visible"
    location="top"
    width="280"
    max-width="calc(100vw - 24px)"
    content-class="bg-surface pa-1"
    :eager="false"
  >
    <template #activator="{ props: activatorProps }">
      <span
        v-bind="activatorProps"
        class="emotion-sentence animate-pulse-on-hover"
        tabindex="0"
        @touchstart.passive="startPress"
        @touchmove.passive="movePress"
        @touchend="endPress"
        @touchcancel="endPress"
        @contextmenu="preventTouchMenu"
        >{{ text }}</span
      >
    </template>
    <GoEmotionClassifier :emotion="scores" compact />
  </v-tooltip>
</template>

<script setup lang="ts">
  import { onBeforeUnmount, ref } from 'vue'
  import type { GoEmotionClassifier as EmotionScores } from '@/types'
  import GoEmotionClassifier from './GoEmotionClassifier.vue'

  defineProps<{ text: string; scores: EmotionScores }>()

  const visible = ref(false)
  let initialTouch: Touch | undefined
  let held = false
  let holdTimer: ReturnType<typeof setTimeout> | undefined
  let hideTimer: ReturnType<typeof setTimeout> | undefined

  function startPress(event: TouchEvent) {
    clearTimeout(holdTimer)
    clearTimeout(hideTimer)
    visible.value = false
    held = false
    initialTouch = event.touches.length === 1 ? event.touches[0] : undefined
    if (!initialTouch) return
    holdTimer = setTimeout(() => {
      held = true
      visible.value = true
    }, 500)
  }

  function movePress(event: TouchEvent) {
    if (!initialTouch || held) return
    const touch = event.touches[0]
    if (
      event.touches.length === 1 &&
      touch &&
      Math.hypot(
        touch.clientX - initialTouch.clientX,
        touch.clientY - initialTouch.clientY,
      ) < 10
    ) {
      return
    }
    clearTimeout(holdTimer)
    initialTouch = undefined
  }

  function endPress(event: TouchEvent) {
    clearTimeout(holdTimer)
    initialTouch = undefined
    if (!held) return
    held = false
    // Consume the hold before the bubble handles edit and swipe gestures.
    event.preventDefault()
    event.stopPropagation()
    hideTimer = setTimeout(() => {
      visible.value = false
    }, 1800)
  }

  function preventTouchMenu(event: MouseEvent) {
    if (initialTouch) event.preventDefault()
  }

  onBeforeUnmount(() => {
    clearTimeout(holdTimer)
    clearTimeout(hideTimer)
  })
</script>

<style scoped>
  .emotion-sentence {
    text-decoration: none;
  }
</style>
