// Generated from Java during Maven process-classes.

export interface ChatParams {
  id?: number | null
  scratchPad: string
  systemMessage?: string | null
  contextSize: number
  batchSize: number
  uBatchSize: number
  maxTokens: number
  softLimit: number
  softLimitPenalty: number
  temperature: number
  minP: number
  topK: number
  bannedPhrases: string[]
  repeatPenalty: number
  freqPenalty: number
  dynamicTemperature: number
  presencePenalty: number
  penaltyLastN: number
  dryMultiplier: number
  dryBase: number
  dryAllowedLength: number
  dryPenaltyLastN: number
  rngSeed: number
  modelEntryId?: number | null
}
