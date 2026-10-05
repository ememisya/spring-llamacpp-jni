<template>
  <v-card class="flex-grow-1">
    <v-row no-gutters>
      <v-col cols="10">
        <slot name="prepend" />
      </v-col>
      <v-col cols="2">
        <v-card variant="flat" class="align-center">
          <v-tooltip :text="messagesLength + ' ' + $t('messagesLengthMessage')">
            <template #activator="{ props }">
              <slot name="append" />
              <v-progress-linear
                v-bind="props"
                :model-value="currentTokens"
                :max="maxTokens"
                :indeterminate="!currentTokens || currentTokens <= 0"
                height="38"
                class="context-progress"
                color="primary"
              >
                <!-- The default slot maps text over the loading bar -->
                <template #default="{ value }">
                  {{ $t('contextProgressTitle') }} {{ Math.ceil(value) }}%
                </template>
              </v-progress-linear>
            </template>
          </v-tooltip>
        </v-card>
      </v-col>
    </v-row>
  </v-card>
</template>

<script setup lang="ts">
  defineProps<{
    messagesLength: number
    maxTokens: number
    currentTokens: number
  }>()
</script>

<style scoped>
  .context-progress {
    min-width: 50px;
    text-align: center;
  }
</style>
