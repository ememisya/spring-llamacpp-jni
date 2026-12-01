<template>
  <v-list-item class="chat-bubble-row" :class="role">
    <template v-if="role === 'assistant'" #prepend>
      <v-avatar size="48" class="chat-avatar">
        <span class="text-white font-weight-bold text-display-large">
          {{ $t('aiNickname') }}
        </span>
      </v-avatar>
    </template>

    <div
      class="d-flex align-center w-100"
      :class="role === 'user' ? 'justify-end' : 'justify-start'"
    >
      <svg
        v-if="role === 'assistant'"
        class="chat-tail assistant-tail"
        width="14"
        height="18"
        viewBox="0 0 14 18"
        aria-hidden="true"
      >
        <path d="M14 0V18L0 9L14 0Z" fill="var(--bubble-color)" />
      </svg>
      <v-card class="chat-bubble custom-bubble" elevation="2" rounded="lg">
        <slot name="actions" />
        <v-card-text class="text" :class="{ 'has-actions': $slots.actions }">
          <slot />
        </v-card-text>
      </v-card>
      <svg
        v-if="role === 'user'"
        class="chat-tail user-tail"
        width="14"
        height="18"
        viewBox="0 0 14 18"
        aria-hidden="true"
      >
        <path d="M0 0V18L14 9L0 0Z" fill="var(--bubble-color)" />
      </svg>
    </div>

    <template v-if="role === 'user'" #append>
      <v-avatar size="48" class="chat-avatar">
        <span class="text-white font-weight-bold text-display-large">
          {{ $t('userNickname') }}
        </span>
      </v-avatar>
    </template>
  </v-list-item>
</template>

<script setup lang="ts">
  import type { ChatMessageRole } from '@/types'

  defineProps<{ role: ChatMessageRole }>()
</script>

<style scoped lang="scss">
  .chat-bubble-row {
    --app-user-bubble: #{$user-bubble-light};
    --app-assistant-bubble: #{$assistant-bubble-light};
    --app-user-avatar: #{$user-avatar-light};
    --app-assistant-avatar: #{$assistant-avatar-light};

    display: flex !important;
    align-items: center;
    margin-bottom: 8px;

    &.v-theme--dark {
      --app-user-bubble: #{$user-bubble-dark};
      --app-assistant-bubble: #{$assistant-bubble-dark};
      --app-user-avatar: #{$user-avatar-dark};
      --app-assistant-avatar: #{$assistant-avatar-dark};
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
    min-width: 210px;
    background-color: var(--bubble-color) !important;
  }

  .has-actions {
    z-index: 0;
  }

  .chat-avatar {
    background-color: var(--avatar-color) !important;
  }

  .chat-tail {
    flex-shrink: 0;
    z-index: 2;
  }
</style>
