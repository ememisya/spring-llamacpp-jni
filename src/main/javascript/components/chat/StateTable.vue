<template>
  <div>
    <div class="state-filters my-4">
      <v-text-field
        v-model="query"
        class="name-filter"
        :label="t('filterStateName')"
        prepend-inner-icon="mdi-magnify"
        clearable
        density="compact"
        hide-details
      />
      <v-text-field
        v-model="from"
        class="date-filter"
        type="date"
        :max="until"
        :label="t('createdFrom')"
        density="compact"
        hide-details
      />
      <v-text-field
        v-model="until"
        class="date-filter"
        type="date"
        :min="from"
        :label="t('createdTo')"
        density="compact"
        hide-details
      />
      <v-btn
        icon="mdi-filter-off-outline"
        variant="text"
        size="small"
        :title="t('clearFilters')"
        :aria-label="t('clearFilters')"
        :disabled="!query && !from && !until"
        @click="clearFilters"
      />
    </div>
    <v-data-table
      :headers="headers"
      :items="filtered"
      :sort-by="[{ key: 'timestamp', order: 'desc' }]"
      :no-data-text="t('noMatchingStates')"
      :mobile="false"
      :hide-default-footer="xs && filtered.length <= 10"
      must-sort
    >
      <template #[`item.title`]="{ item }">
        <StateName
          :id="item.id"
          :key="item.id"
          :name="item.name"
          :readonly="false"
          @renamed="(id, name) => emit('renamed', id, name)"
        />
      </template>
      <template #[`item.timestamp`]="{ item }">
        <time :class="{ 'text-no-wrap': !xs }" :datetime="item.timestamp">{{
          formatStateTime(item.timestamp)
        }}</time>
      </template>
      <template #[`item.actions`]="{ item }">
        <v-btn
          class="state-details"
          size="small"
          variant="tonal"
          color="primary"
          aria-haspopup="dialog"
          @click="emit('details', item.id)"
        >
          {{ t('stateDetails') }}
        </v-btn>
      </template>
    </v-data-table>
  </div>
</template>

<script setup lang="ts">
  import { ref, computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ChatStateIdentifier } from '@/model'
  import { useDisplay } from 'vuetify'
  import { VDataTable } from 'vuetify/components/VDataTable'
  import { formatStateTime } from '@/utils/state-name'
  import StateName from './StateName.vue'

  const props = defineProps<{
    states: (ChatStateIdentifier & { title: string })[]
  }>()
  const emit = defineEmits<{
    details: [id: number]
    renamed: [id: number, name: string | null]
  }>()
  const { locale, t } = useI18n()
  const { xs } = useDisplay()
  const query = ref('')
  const from = ref('')
  const until = ref('')
  const headers = computed(() => [
    { title: t('stateName'), key: 'title' },
    { title: t('dateCreated'), key: 'timestamp' },
    ...(xs.value
      ? []
      : [{ title: t('stateModelCount'), key: 'modelCount', sortable: false }]),
    { title: t('stateActions'), key: 'actions', sortable: false, width: 1 },
  ])
  const filtered = computed(() => {
    const needle = query.value?.trim().toLocaleLowerCase(locale.value)
    return props.states.filter((state) => {
      const date = state.timestamp.slice(0, 10)
      return (
        (!from.value || date >= from.value) &&
        (!until.value || date <= until.value) &&
        (!needle ||
          state.title.toLocaleLowerCase(locale.value).includes(needle))
      )
    })
  })

  function clearFilters() {
    query.value = from.value = until.value = ''
  }
</script>

<style scoped>
  .state-filters {
    display: grid;
    grid-template-columns: minmax(0, 1fr) repeat(2, minmax(0, 10.5rem)) auto;
    gap: 8px;
    align-items: center;
  }

  .date-filter {
    min-width: 0;
  }

  @media (width < 600px) {
    .state-filters {
      grid-template-columns: repeat(2, minmax(0, 8.5rem)) auto;
      gap: 6px;
    }

    .name-filter {
      grid-column: 1 / -1;
    }

    .date-filter :deep(.v-field) {
      --v-field-padding-start: 6px;
      --v-field-padding-end: 6px;
    }

    .date-filter :deep(input) {
      min-width: 0;
      font-size: 0.8125rem;
    }

    .state-details {
      padding-inline: 6px;
      letter-spacing: normal;
    }

    :deep(.v-data-table :is(th, td)) {
      padding-inline: 4px !important;
    }
  }
</style>
