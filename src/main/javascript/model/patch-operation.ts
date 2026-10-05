// Generated from Java during Maven process-classes.

import type { PatchOperationType } from './patch-operation-type'

export interface PatchOperation {
  op: PatchOperationType
  path: string
  value?: unknown
  from?: string
}
