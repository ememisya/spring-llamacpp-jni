<template>
  <div class="d-flex align-center justify-center">
    <v-menu
      v-model="open"
      :close-on-content-click="false"
      location="bottom end"
      width="350"
      max-width="min(350px, calc(100vw - 24px))"
    >
      <template #activator="{ props: activator }">
        <v-btn
          v-bind="activator"
          icon
          size="x-small"
          density="compact"
          variant="text"
          aria-haspopup="dialog"
          :aria-label="
            $t(summary ? 'editChatSummary' : 'associateMessageSummary')
          "
          :disabled="disabled"
        >
          <v-icon>{{
            summary ? 'mdi-text-box-outline' : 'mdi-link-variant'
          }}</v-icon>
          <v-tooltip
            activator="parent"
            location="top"
            max-width="360"
            :disabled="open"
          >
            <span class="summary-preview">
              {{ summary?.content ?? $t('associateMessageSummary') }}
            </span>
          </v-tooltip>
        </v-btn>
      </template>
      <v-card
        :title="$t('messageSummaryTitle')"
        role="dialog"
        :aria-label="$t('messageSummaryTitle')"
      >
        <v-card-text>
          <SummaryModelDetails
            v-if="summary"
            :summary="summary"
            :disabled="disabled"
            @parameters="openParameters"
          />
          <v-textarea
            v-if="summary"
            v-model="draft"
            :label="$t('chatSummaryText')"
            :error-messages="draft.trim() ? null : $t('emptySummary')"
            :disabled="disabled"
            rows="3"
            @change="commit"
          />
          <v-select
            v-model="selectedId"
            :items="summaries"
            :item-title="summaryLabel"
            item-value="id"
            :label="$t('chooseSummary')"
            :disabled="disabled"
            density="compact"
            hide-details
          />
        </v-card-text>
        <v-card-actions class="flex-wrap">
          <v-btn
            v-if="summary"
            :disabled="disabled"
            @click="selectSummary(null)"
          >
            {{ $t('disassociateMessageSummary') }}
          </v-btn>
          <v-spacer />
          <v-btn
            color="primary"
            :disabled="
              disabled || selectedId === null || selectedId === summary?.id
            "
            @click="selectSummary(selectedId)"
          >
            {{ $t('associateMessageSummary') }}
          </v-btn>
        </v-card-actions>
      </v-card>
    </v-menu>
  </div>
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue'
  import { summaryLabel, type ChatSummary } from '@/utils/chat-summary'
  import SummaryModelDetails from './SummaryModelDetails.vue'

  const props = defineProps<{
    summaries: ChatSummary[]
    summary: ChatSummary | undefined
    disabled: boolean
  }>()
  const emit = defineEmits<{
    parameters: [id: number]
    'update-summary': [update: { id: string; content: string }]
    'select-summary': [id: string | null]
  }>()
  const open = ref(false)
  const draft = ref('')
  const selectedId = ref<string | null>(null)

  watch([open, () => props.summary?.id], ([isOpen]) => {
    if (isOpen) {
      draft.value = props.summary?.content ?? ''
      selectedId.value = props.summary?.id ?? null
    }
  })

  function commit() {
    const summary = props.summary
    if (
      !props.disabled &&
      summary &&
      draft.value.trim() &&
      draft.value !== summary.content
    ) {
      emit('update-summary', { id: summary.id, content: draft.value })
    }
  }

  function openParameters(id: number) {
    commit()
    open.value = false
    emit('parameters', id)
  }

  function selectSummary(id: string | null) {
    commit()
    emit('select-summary', id)
    open.value = false
  }
</script>

<style scoped>
  .summary-preview {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
</style>
