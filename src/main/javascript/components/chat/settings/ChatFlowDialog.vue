<template>
  <v-btn
    size="small"
    variant="text"
    :disabled="disabled || loading"
    @click="show"
  >
    {{ t('chatFlowTitle') }}
  </v-btn>
  <v-dialog
    v-model="open"
    persistent
    max-width="860"
    content-class="drawer-model-menu"
    scrollable
  >
    <v-card :title="t('chatFlowTitle')">
      <v-card-text>
        <v-progress-linear v-if="loading" indeterminate />
        <v-alert v-if="error" class="mb-4" type="error" density="compact">{{
          error
        }}</v-alert>
        <template v-if="loaded">
          <p class="text-body-2 mb-2">{{ t('chatFlowHelp') }}</p>
          <p class="text-body-2 mb-4">{{ t('chatFlowLogicHelp') }}</p>
          <div class="d-flex flex-column ga-3">
            <ChatFlowRuleEditor
              v-for="(item, index) in draft"
              :key="item.key"
              v-model="item.rule"
              :models="models"
              :position="index + 1"
              :total="draft.length"
              :disabled="disabled || saving"
              @move="moveRule(index, $event)"
              @remove="draft.splice(index, 1)"
            />
          </div>
          <v-btn
            class="mt-4"
            variant="tonal"
            prepend-icon="mdi-plus"
            :disabled="disabled || saving"
            @click="addRule"
          >
            {{ t('chatFlowAddRule') }}
          </v-btn>
        </template>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn :disabled="saving" @click="open = false">{{
          t('cancelModelEntry')
        }}</v-btn>
        <v-btn
          color="primary"
          :loading="saving"
          :disabled="disabled || !canSave"
          @click="save"
        >
          {{ t('chatFlowSaveRules') }}
        </v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<script setup lang="ts">
  import { computed, ref } from 'vue'
  import { useI18n } from 'vue-i18n'
  import ChatFlowRuleEditor from './ChatFlowRuleEditor.vue'
  import { getChatFlow, putChatFlow } from '@/api/chat-flow'
  import { showSnackbar } from '@/composables/useSnackbar'
  import type { ChatFlow, ChatFlowRule, ModelEntry } from '@/types'
  import { getRequestErrorMessage } from '@/utils/request'
  import { isCompleteChatFlowRule } from '@/utils/chat-flow'

  const props = defineProps<{
    models: ModelEntry[]
    disabled?: boolean
    readRules?: () => Promise<ChatFlow>
    saveRules?: (rules: ChatFlow) => Promise<unknown>
  }>()
  const { t } = useI18n()
  const open = ref(false)
  const loading = ref(false)
  const loaded = ref(false)
  const saving = ref(false)
  const error = ref('')
  const draft = ref<{ key: number; rule: ChatFlowRule }[]>([])
  let nextKey = 0
  const canSave = computed(
    () =>
      loaded.value &&
      draft.value.every(({ rule }) => isCompleteChatFlowRule(rule)),
  )

  async function show() {
    open.value = true
    loaded.value = false
    loading.value = true
    error.value = ''
    try {
      const rules = await (props.readRules ?? getChatFlow)()
      draft.value = rules.map((rule) => ({
        key: nextKey++,
        rule: {
          ...rule,
          previousModels: rule.previousModels.map((condition) => ({
            ...condition,
          })),
          emotions: rule.emotions.map((condition) => ({ ...condition })),
        },
      }))
      loaded.value = true
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, t('chatFlowLoadFailed'))
    } finally {
      loading.value = false
    }
  }

  function addRule() {
    draft.value.push({
      key: nextKey++,
      rule: {
        id: null,
        previousModels: [],
        emotions: [
          { category: null, operator: 'GT', threshold: null, join: 'AND' },
        ],
        targetModelId: null,
      },
    })
  }

  function moveRule(index: number, direction: -1 | 1) {
    const destination = index + direction
    if (destination < 0 || destination >= draft.value.length) return
    const [item] = draft.value.splice(index, 1)
    draft.value.splice(destination, 0, item)
  }

  async function save() {
    if (!canSave.value || saving.value || props.disabled) return
    saving.value = true
    error.value = ''
    try {
      await (props.saveRules ?? putChatFlow)(
        draft.value.map(({ rule }) => rule),
      )
      open.value = false
      showSnackbar(t('chatFlowSaved'), 'success', 2500)
    } catch (failure: unknown) {
      error.value = getRequestErrorMessage(failure, t('chatFlowSaveFailed'))
    } finally {
      saving.value = false
    }
  }
</script>
