<template>
  <v-dialog v-model="open" scrollable max-width="620">
    <v-card :title="$t('manageSummariesTitle')">
      <v-card-text>
        <SummaryModelDetails
          :summary="summary"
          :disabled="disabled"
          @parameters="emit('parameters', $event)"
        />
        <v-row>
          <v-col cols="12" sm="5">
            <h2 class="text-subtitle-1 mb-2">{{ $t('summaryListTitle') }}</h2>
            <v-list
              v-if="chat.summaries.length"
              class="summary-list border rounded"
              :aria-label="$t('summaryListTitle')"
              lines="two"
            >
              <v-list-item
                v-for="entry in chat.summaries"
                :key="entry.id"
                tag="button"
                type="button"
                class="w-100 text-left"
                :active="entry.id === selectedId"
                :aria-pressed="entry.id === selectedId"
                :title="summaryLabel(entry)"
                :subtitle="$t('summaryMessageCount', entry.messageIds.length)"
                @click="edit(entry.id)"
              />
            </v-list>
            <p v-else>{{ $t('noSummaries') }}</p>
            <v-btn
              class="mt-3"
              prepend-icon="mdi-plus"
              variant="outlined"
              :disabled="disabled"
              @click="edit(null)"
            >
              {{ $t('newSummary') }}
            </v-btn>
          </v-col>
          <v-col v-if="creating || summary" cols="12" sm="7">
            <v-textarea
              v-model="draft"
              :label="$t('chatSummaryText')"
              :error-messages="
                !creating && !draft.trim() ? $t('emptySummary') : null
              "
              :disabled="disabled"
              rows="7"
              @change="commit"
            />
          </v-col>
        </v-row>
      </v-card-text>
      <v-card-actions class="flex-wrap">
        <v-btn
          v-if="summary"
          color="error"
          prepend-icon="mdi-delete-outline"
          :disabled="disabled"
          @click="remove"
        >
          {{ $t('deleteSummary') }}
        </v-btn>
        <v-btn
          v-if="creating"
          color="primary"
          :disabled="disabled || !draft.trim()"
          @click="create"
        >
          {{ $t('createSummary') }}
        </v-btn>
        <v-spacer />
        <v-btn
          :disabled="!!summary && !draft.trim() && !disabled"
          @click="done"
        >
          {{ $t('doneButtonTitle') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue'
  import { useChatStore } from '@/store/chatStore'
  import { summaryLabel } from '@/utils/chat-summary'
  import SummaryModelDetails from '../SummaryModelDetails.vue'

  const open = defineModel<boolean>({ required: true })
  const props = defineProps<{ disabled: boolean }>()
  const emit = defineEmits<{ parameters: [id: number] }>()
  const chat = useChatStore()
  const selectedId = ref<string | null>(null)
  const creating = ref(false)
  const draft = ref('')
  const summary = computed(() =>
    chat.summaries.find(({ id }) => id === selectedId.value),
  )

  watch(open, (visible) => {
    if (visible) {
      selectedId.value = null
      const latest =
        chat.summaries.findLast(({ messageIds }) => messageIds.length > 0) ??
        chat.summaries.at(-1)
      edit(latest?.id ?? null, false)
    }
  })

  function edit(id: string | null, create = id === null) {
    commit()
    selectedId.value = id
    creating.value = create
    draft.value = summary.value?.content ?? ''
  }

  function commit() {
    if (!props.disabled && summary.value && draft.value.trim()) {
      chat.updateSummary(summary.value.id, draft.value)
    }
  }

  function create() {
    const id = chat.createSummary(draft.value)
    if (id !== null) edit(id)
  }

  function remove() {
    if (!summary.value) return
    chat.deleteSummary(summary.value.id)
    edit(chat.summaries[0]?.id ?? null, false)
  }

  function done() {
    commit()
    open.value = false
  }
</script>

<style scoped>
  .summary-list {
    max-height: min(42vh, 19rem);
    overflow-y: auto;
  }
</style>
