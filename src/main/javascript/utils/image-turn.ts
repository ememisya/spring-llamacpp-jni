import {
  generateImage,
  generateScenePrompt,
  type ChatTurnStep,
} from './chat-inference'
import {
  saveChatTurn,
  type ImageTurn,
  type ChatTurnProgress,
} from './chat-turn'

export function imageProgress(turn: ImageTurn): ChatTurnProgress {
  return {
    stage: turn.scene ? 'writingScenePrompt' : 'generatingImage',
    text: turn.text,
  }
}

// Both entry points converge on the same image request. The server owns
// prompt expansion according to the active feature slots.
export async function generateImageTurn(
  turn: ImageTurn,
  step: ChatTurnStep,
  progress: ChatTurnProgress,
): Promise<string> {
  if (turn.scene) {
    const prompt = await generateScenePrompt(turn.scene, step)
    step.signal.throwIfAborted()
    // Resume from the ordinary image request if the browser reconnects.
    turn.text = prompt
    delete turn.scene
    saveChatTurn(turn)
    Object.assign(progress, imageProgress(turn))
  }

  const { negativePrompt, imageToImage } = turn.settings ?? {}
  return generateImage(
    {
      prompt: turn.text,
      ...(turn.references?.length && { references: turn.references }),
      ...(negativePrompt && { negativePrompt }),
      ...(imageToImage != null && { imageToImage }),
    },
    step,
    (update, stalled) => {
      progress.image = update
      progress.stalled = stalled
    },
  )
}
