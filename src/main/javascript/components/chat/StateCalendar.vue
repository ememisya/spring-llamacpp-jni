<template>
  <div class="mt-4">
    <v-row class="mb-4 align-center">
      <v-col cols="12" sm="6" class="d-flex justify-center align-center">
        <v-select
          v-model="selectedMonth"
          :items="monthsList"
          item-title="text"
          item-value="value"
          variant="plain"
          hide-details
          density="compact"
          class="text-h5 font-weight-bold mx-2 selected-month"
        ></v-select>

        <v-select
          v-model="selectedYear"
          :items="yearsList"
          variant="plain"
          hide-details
          density="compact"
          class="text-h5 font-weight-bold mx-2 selected-year"
        ></v-select>
      </v-col>

      <v-col cols="12" sm="3" class="d-flex justify-end">
        <v-select
          v-model="calendarView"
          :items="[
            { title: t('monthViewTitle'), value: 'month' },
            { title: t('dayViewTitle'), value: 'day' },
          ]"
          :label="t('calendarView')"
          variant="outlined"
          density="compact"
          hide-details
          class="calendar-view-select"
        ></v-select>
      </v-col>
      <v-col cols="12" sm="3" class="d-flex align-center">
        <v-btn
          icon="mdi-chevron-left"
          variant="text"
          @click="calendarRef?.prev()"
        ></v-btn>
        <v-btn
          v-tooltip="t('todayButtonTooltip')"
          icon="mdi-calendar"
          size="small"
          @click="setToday"
        ></v-btn>
        <v-btn
          icon="mdi-chevron-right"
          variant="text"
          @click="calendarRef?.next()"
        ></v-btn>
      </v-col>
    </v-row>

    <v-sheet>
      <v-calendar
        ref="calendarRef"
        v-model="focusDate"
        :locale="locale"
        :type="calendarView"
        :events="formattedEvents"
        color="primary"
        @click:date="switchToDayView"
        @click:more="switchToDayView"
      >
        <template #event="{ event }">
          <button
            type="button"
            :title="event.title"
            class="calendar-event w-100 px-2 text-white cursor-pointer fill-height d-flex align-center"
            @click.stop="emit('details', event.id)"
          >
            <strong class="text-truncate">{{ event.title }}</strong>
          </button>
        </template>
      </v-calendar>
    </v-sheet>
  </div>
</template>

<script setup lang="ts">
  import { ref, computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import type { ChatStateIdentifier } from '@/model'
  import { VCalendar } from 'vuetify/components/VCalendar'

  const props = defineProps<{
    states: (ChatStateIdentifier & { title: string })[]
  }>()
  const emit = defineEmits<{ details: [id: number] }>()
  const { locale, t } = useI18n()

  const calendarRef = ref<InstanceType<typeof VCalendar> | null>(null)
  const calendarView = ref<'month' | 'day'>('month')
  const focusDate = ref(new Date(props.states[0]?.timestamp ?? Date.now()))
  const monthsList = computed(() =>
    Array.from({ length: 12 }, (_, value) => ({
      text: new Date(2000, value, 1).toLocaleString(locale.value, {
        month: 'long',
      }),
      value,
    })),
  )
  const yearsList = computed(() =>
    Array.from(
      new Set([
        new Date().getFullYear(),
        focusDate.value.getFullYear(),
        ...props.states.map(({ timestamp }) =>
          new Date(timestamp).getFullYear(),
        ),
      ]),
    ).sort((a, b) => b - a),
  )
  const selectedMonth = computed({
    get: () => focusDate.value.getMonth(),
    set: (month) => {
      focusDate.value = new Date(selectedYear.value, month, 1)
    },
  })
  const selectedYear = computed({
    get: () => focusDate.value.getFullYear(),
    set: (year) => {
      focusDate.value = new Date(year, selectedMonth.value, 1)
    },
  })
  const formattedEvents = computed(() =>
    props.states.map((state) => {
      const time = state.timestamp.split('.')[0]!
      return {
        title: state.title,
        start: time,
        end: time,
        allDay: false,
        id: state.id,
      }
    }),
  )

  const switchToDayView = (
    _event: Event,
    eventPayload?: string | { date?: string; id?: string; value?: string },
  ) => {
    const targetDateStr =
      typeof eventPayload === 'string'
        ? eventPayload
        : eventPayload?.date || eventPayload?.id || eventPayload?.value
    if (!targetDateStr) return

    const [year, month, day] =
      targetDateStr.split(' ')[0]?.split('-').map(Number) ?? []
    if (year !== undefined && month !== undefined && day !== undefined) {
      const localDate = new Date(year, month - 1, day)
      focusDate.value = localDate
      calendarView.value = 'day'
    }
  }

  const setToday = () => {
    focusDate.value = new Date()
  }
</script>

<style scoped>
  .selected-month {
    min-width: 150px;
    text-align: right;
  }

  .selected-year {
    min-width: 80px;
  }

  .calendar-view-select {
    min-width: 100px;
  }

  .calendar-event {
    font-size: 14px;
  }
</style>
