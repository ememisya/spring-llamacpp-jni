<template>
  <v-list-item class="chat-bubble-row" :class="role">
    <template v-if="role === 'assistant'" #prepend>
      <ChatAvatar assistant />
    </template>

    <div
      class="d-flex align-center w-100"
      :class="role === 'user' ? 'justify-end' : 'justify-start'"
    >
      <svg
        v-if="role === 'assistant'"
        class="chat-tail"
        width="14"
        height="18"
        viewBox="0 0 14 18"
        aria-hidden="true"
      >
        <path d="M14 0V18L0 9L14 0Z" fill="var(--bubble-color)" />
      </svg>
      <v-card
        class="chat-bubble"
        :class="{ 'image-bubble': $slots.image }"
        elevation="2"
        rounded="lg"
      >
        <div v-if="$slots.actions" class="bubble-actions">
          <slot name="actions" />
        </div>
        <v-card-text :class="flush ? 'pa-0' : 'pa-3'">
          <slot name="image" />
          <slot />
        </v-card-text>
      </v-card>
      <svg
        v-if="role === 'user'"
        class="chat-tail"
        width="14"
        height="18"
        viewBox="0 0 14 18"
        aria-hidden="true"
      >
        <path d="M0 0V18L14 9L0 0Z" fill="var(--bubble-color)" />
      </svg>
    </div>

    <template v-if="role === 'user'" #append>
      <ChatAvatar />
    </template>
  </v-list-item>
</template>

<script setup lang="ts">
  import ChatAvatar from './ChatAvatar.vue'
  import type { ChatMessageRole } from '@/domain'

  defineProps<{ role: ChatMessageRole; flush?: boolean }>()
</script>

<style scoped lang="scss">
  @use '@/styles/variables' as theme;

  .chat-bubble-row {
    --app-user-bubble: #{theme.$user-bubble-light};
    --app-assistant-bubble: #{theme.$assistant-bubble-light};
    --app-user-avatar: #{theme.$user-avatar-light};
    --app-assistant-avatar: #{theme.$assistant-avatar-light};

    display: flex !important;
    align-items: center;
    margin-bottom: 8px;
    padding-inline: 0;

    &.v-theme--dark {
      --app-user-bubble: #{theme.$user-bubble-dark};
      --app-assistant-bubble: #{theme.$assistant-bubble-dark};
      --app-user-avatar: #{theme.$user-avatar-dark};
      --app-assistant-avatar: #{theme.$assistant-avatar-dark};
    }

    &.user {
      justify-content: flex-end;
      --bubble-color: var(--app-assistant-bubble);
      --avatar-color: var(--app-user-avatar);
    }

    &.assistant {
      justify-content: flex-start;
      --bubble-color: var(--app-user-bubble);
      --avatar-color: var(--app-assistant-avatar);
    }
  }

  .chat-bubble {
    position: relative;
    max-width: 60%;
    min-width: 0;
    background-color: var(--bubble-color) !important;
  }

  @media (width <= 600px) {
    .chat-bubble-row {
      padding-inline: 4px;
    }

    .chat-bubble {
      max-width: calc(100% - 14px);
    }
  }

  .chat-bubble:has([contenteditable='true']) {
    min-width: min(210px, calc(100% - 14px));
  }

  .image-bubble {
    max-width: calc(100% - 14px);
    min-width: 0;
  }

  .chat-bubble:has(.bubble-actions) {
    display: flex;
    flex-direction: row-reverse;

    .v-card-text {
      flex: 1 1 auto;
      min-width: 0;
      padding-inline-end: 0 !important;
    }
  }

  .bubble-actions {
    flex-shrink: 0;
    padding: 2px;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 2px;
  }

  :slotted(.bubble-action) {
    width: 20px;
    height: 20px;
    min-width: 20px;
    min-height: 20px;
    padding: 0;
  }

  .chat-bubble-row :deep(.v-list-item__spacer) {
    width: 0 !important;
  }

  .chat-bubble-row :deep(.v-list-item__content) {
    flex: 1 1 auto;
    min-width: 0;
  }

  .chat-tail {
    flex-shrink: 0;
    z-index: 2;
  }
</style>
