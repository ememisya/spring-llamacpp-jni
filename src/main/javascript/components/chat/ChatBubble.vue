<template>
  <v-list-item class="chat-bubble-row" :class="role">
    <template v-if="role === 'assistant'" #prepend>
      <v-avatar size="48" class="chat-avatar">
        <span class="text-white font-weight-bold">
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
        <v-card-text :class="flush ? 'pa-0' : 'px-5'">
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
      <v-avatar size="48" class="chat-avatar">
        <span class="text-white font-weight-bold">
          {{ $t('userNickname') }}
        </span>
      </v-avatar>
    </template>
  </v-list-item>
</template>

<script setup lang="ts">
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
    min-width: 210px;
    background-color: var(--bubble-color) !important;
  }

  @media (width <= 600px) {
    .chat-bubble-row {
      padding-inline: 4px;

      :deep(.v-list-item__prepend > .v-list-item__spacer) {
        width: 8px;
      }
    }

    .chat-bubble {
      min-width: min(210px, calc(100% - 14px));
      max-width: calc(100% - 14px);
    }
  }

  .image-bubble {
    max-width: calc(100% - 14px);
    min-width: 0;
  }

  .bubble-actions {
    position: absolute;
    top: 2px;
    right: 2px;
    z-index: 1;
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

  .chat-avatar {
    background-color: var(--avatar-color) !important;
  }

  .chat-tail {
    flex-shrink: 0;
    z-index: 2;
  }
</style>
