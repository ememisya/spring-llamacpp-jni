<template>
  <v-divider class="my-2" />
  <v-btn
    block
    class="justify-start"
    variant="text"
    prepend-icon="mdi-account-circle-outline"
    @click="editing = true"
  >
    {{ t('profileSettings') }}
  </v-btn>
  <v-btn
    block
    class="justify-start"
    color="error"
    variant="text"
    prepend-icon="mdi-logout"
    :loading="ending"
    @click="logout"
  >
    {{ t('endSession') }}
  </v-btn>
  <v-dialog v-model="editing" max-width="410">
    <v-card :title="t('profileSettings')">
      <v-card-text>
        <div class="text-caption text-medium-emphasis">{{ t('username') }}</div>
        <div class="text-body-1 text-truncate mb-3">
          {{ identity?.username }}
        </div>
        <v-text-field
          v-model.trim="profile.displayName"
          :label="t('displayName')"
          :placeholder="identity?.username"
          maxlength="48"
          density="comfortable"
          variant="outlined"
          hide-details
          class="mb-3"
        />
        <ProfilePicture
          v-model="profile.userAvatar"
          :label="t('userPicture')"
          icon="mdi-account"
        />
        <v-divider class="my-5" />
        <v-text-field
          v-model.trim="profile.assistantName"
          :label="t('assistantName')"
          :placeholder="t('aiNickname')"
          maxlength="48"
          density="comfortable"
          variant="outlined"
          hide-details
          class="mb-3"
        />
        <ProfilePicture
          v-model="profile.assistantAvatar"
          :label="t('assistantPicture')"
          icon="mdi-robot-outline"
        />
        <p class="text-body-2 text-medium-emphasis mt-4">
          {{ t('profileHint') }}
        </p>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn color="primary" @click="editing = false">{{
          t('doneTitle')
        }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { identity, profile } from '@/utils/workspace'
  import { endSession } from '@/composables/useSession'
  import ProfilePicture from './ProfilePicture.vue'

  const { t } = useI18n()
  const editing = ref(false)
  const ending = ref(false)
  async function logout() {
    ending.value = true
    try {
      await endSession()
    } finally {
      ending.value = false
    }
  }
</script>
