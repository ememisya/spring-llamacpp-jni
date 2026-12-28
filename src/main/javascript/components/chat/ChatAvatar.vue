<template>
  <div class="chat-identity" :title="name">
    <v-avatar :aria-label="name" size="48" class="chat-avatar">
      <img v-if="avatar" :src="avatar" :alt="name" width="48" height="48" />
      <span v-else class="text-white font-weight-bold">{{
        Array.from(name).slice(0, 2).join('')
      }}</span>
    </v-avatar>
    <span class="avatar-name text-caption text-truncate">{{ name }}</span>
  </div>
</template>
<script setup lang="ts">
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { identity, profile } from '@/utils/workspace'

  const props = defineProps<{ assistant?: boolean }>()
  const { t } = useI18n()
  const name = computed(() =>
    props.assistant
      ? profile.value.assistantName || t('aiNickname')
      : profile.value.displayName ||
        identity.value?.username ||
        t('userNickname'),
  )
  const avatar = computed(() =>
    props.assistant ? profile.value.assistantAvatar : profile.value.userAvatar,
  )
</script>

<style scoped>
  .chat-identity {
    display: flex;
    flex-direction: column;
    align-items: center;
    width: 4rem;
  }

  .chat-avatar {
    background-color: var(--avatar-color) !important;
  }

  .avatar-name {
    max-width: 100%;
    margin-top: 2px;
  }
</style>
