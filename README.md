## Spring llama.cpp JNI

[![Java instruction coverage](.github/badges/jacoco.svg)](https://github.com/ememisya/spring-llamacpp-jni/actions/workflows/coverage.yml)
[![Java branch coverage](.github/badges/branches.svg)](https://github.com/ememisya/spring-llamacpp-jni/actions/workflows/coverage.yml)

![](assets/sample_interface.png)

The application keeps one model in native memory at a time. Each inference
request identifies its model by catalog ID, so the chat selection stays
available while the backend loads encoder or speech models.  This is done to
keep the application memory footprint small so that it can run on common gaming
desktops and laptops with NVIDIA CUDA or Apple Metal support.

Each chat completion, encoder call, and speech generation uses a fresh
inference context. Prompt token counting uses the model's vocabulary and
chat template without allocating a context.

Parler-TTS GGUF files are available from:

  * [mmwillet2/Parler_TTS_GGUF on Hugging Face](https://huggingface.co/mmwillet2/Parler_TTS_GGUF)
  * [ememisya/parler-tts-gguf on Hugging Face](https://huggingface.co/ememisya/parler-tts-gguf)

By running the models locally you own your data and preserve your privacy.

#### Model catalog and saved chats

Open the settings drawer and choose **Add model**. Enter a display name, the
model role, and the path to the weights on the backend host. Use `0` for CPU
only or `-1` for full offload (automatic fitting for image models). Choose **Load** to
switch chat models using the picker above **System Message**.

Under **Manage Settings**, open **Registered models** and select an entry.
Changes to the registration and its **Model parameters** are saved as you edit.
Choose **Done** to close the editor or **Delete model** to remove the
registration and its model defaults after confirmation.
The new layer count applies the next time the app uses that model.

**Save state** creates a restore point. Each restore point
owns its database records. **Load state** replaces the working configuration
and transcript with those values, including saved model paths and GPU layers.
The model files still need to be available at the saved paths.

In the toolbar settings, **Export Chat** saves messages and summaries as JSON
or plain text. JSON preserves summary links, images, reference images, and audio.
Plain text shows the prompt for each generated image and lists summaries at the
end. **Import Chat** replaces all current messages and summaries with those
in the JSON file. Older exports without summaries clear the existing summaries.
Model settings stay the same.

Open a message’s summary or choose **Manage summaries** to see which model
generated it. **Parameters** edits that model’s current settings for future
summaries. The recorded percentage counts the source messages and any included
earlier summaries against the chat model’s context window. It can differ from
the target because the app selects whole messages. For manual or older summaries
without generation details, the shortcut opens the configured summary model.

#### FLUX image generation

Build llama.cpp and JNI together. In **Add model**, register each file on the
server separately. Choose the transformer in **Feature Slots → Image
generation**. The app selects the first registered model for each FLUX slot,
including the optional upsampler and LoRA adapter. Select a scene prompt
model manually to enable Draw Scene. Changing the transformer switches the
encoder and VAE controls to that family.

| Transformer | Required text encoders | Required autoencoder |
| --- | --- | --- |
| [FLUX.1 dev](https://huggingface.co/unsloth/FLUX.1-dev-GGUF) | [CLIP-L](https://huggingface.co/comfyanonymous/flux_text_encoders/blob/main/clip_l.safetensors) safetensors and T5-XXL GGUF or safetensors, including `t5xxl_fp8_e4m3fn.safetensors` | 16-channel FLUX.1 VAE, e.g. `flux.1-schnell-ae.safetensors` |
| [FLUX.2 dev](https://huggingface.co/unsloth/FLUX.2-dev-GGUF) | [Mistral Small 3.2 24B Instruct](https://huggingface.co/unsloth/Mistral-Small-3.2-24B-Instruct-2506-GGUF) GGUF | 32-channel FLUX.2 VAE |
| [FLUX.2 Klein or Klein Base](https://github.com/black-forest-labs/flux2/blob/main/src/flux2/util.py) | Qwen3-4B for 4B or Qwen3-8B for 9B, registered as the FLUX.2 Klein text encoder | Same FLUX.2 VAE |
| [FLUX.3 Image Klein](https://huggingface.co/AtomicChat/FLUX-3-Image-Klein-GGUF) (distilled) or [FLUX.3 Image Klein Base](https://github.com/black-forest-labs/flux-3-image-klein) | Qwen3-VL 4B Instruct GGUF | Same FLUX.2 VAE |

Both VAEs use BFL safetensors. Check the channel count when two files share
the name `ae.safetensors`. The FLUX.1 text encoders have their own roles,
separate from the speech encoder. For standalone safetensors the application
includes the [CLIP BPE vocabulary](https://github.com/openai/CLIP) and
[T5 tokenizer](https://huggingface.co/google-t5/t5-small/blob/main/tokenizer.json).
Register the actual model weights locally.

**Text** is the default. The **Image** tab appears when every required stage
has a matching registration in **Feature Slots**. The backend reports missing
files when generation starts. A chat model is optional.
Describe the scene and press Enter. Use the paperclip to attach JPEG or PNG files.

- **Reference** is the default, even for a single attachment. Generation
  starts from noise and uses your prompt and the attached images as guidance.
  Without an attachment, the prompt alone guides generation.
- Choose **Image-to-image** on FLUX.1 or FLUX.2 to start from exactly one
  attached image. The server center-crops and resizes it to the output grid.
  **Denoising strength** applies only in this mode (default 0.75).
  Lower values preserve more of the original. At 1 the source has no influence.
  You can switch modes without reattaching the image. Remove extra references
  before switching to Image-to-image.
- FLUX.1 dev accepts one reference. This is experimental on the standard dev
  checkpoint and uses the [Kontext reference layout](https://github.com/black-forest-labs/flux/blob/main/src/flux/sampling.py).
- FLUX.2 Klein and Klein Base accept up to four references. This app allows up to ten for dev.
  [Black Forest Labs recommends six or fewer for dev](https://docs.bfl.ai/flux_2/flux2_overview).
  Use a GGUF with architecture `qwen3` for Klein. The similarly named
  `qwen3-vl-flux2-8b` declares `qwen3vl` and cannot replace Qwen3-8B.
- FLUX.3 accepts up to ten ordered references and only offers Reference mode.
  All models fit references to a combined 512 × 512 pixel budget and encode
  each separately with the VAE. The combined upload limit is 3 MB after browser compression.
- API requests use `references` for both modes. Set `imageToImage` to `true`
  to use the single attachment as the starting image. Omitting the flag
  keeps the default reference behavior.
- Select **Klein Base** for an undistilled checkpoint. The **Negative prompt**
  field beside the paperclip lets you describe what to exclude. An empty
  field uses unconditional guidance. A scale of 1 disables the negative pass.

Each tab keeps its own draft. During generation, the assistant bubble shows the
current stage and completed diffusion steps. The browser checks every two seconds
and reconnects to the same turn if a check times out. Refreshing also resumes
a pending turn.

Select a generated image to view the prompt, settings and references.
**Recreate** copies the inputs and attachment mode to an editable Image draft
when the current pipeline supports that mode. Press Enter to submit it.
**Parameters** opens the original
transformer's current settings while it remains registered. The browser caches
the PNG and references in IndexedDB and includes them in **Save state**.

**Draw Scene** and the **FLUX prompt upsampler** are independent optional
slots on every transformer, including FLUX.3. Clear either slot to disable it.

| Prompt source | Upsampler off | Upsampler assigned |
| --- | --- | --- |
| **Image** tab | Typed prompt → FLUX | Typed prompt → upsampler → FLUX |
| **Draw Scene** | Conversation → scene prompt model → FLUX | Conversation → scene prompt model → upsampler → FLUX |

- To enable **Draw Scene**, register a chat GGUF as a **Scene Prompt Model**
  and select it in **Feature Slots → Image generation**. In **Registered
  models → Model parameters**, edit the scene system message and the image
  prompt generation message. The scene system message defaults to
  `${chatModelSystemMessage}`. Draw Scene replaces this placeholder with
  the active chat model’s system message, or empty text if none is set.
  You can add instructions around the placeholder or replace it entirely.
  The image prompt generation message follows the conversation as the final
  user instruction. Clearing the system message omits it. Clearing the
  generation message restores the default instruction.
- API clients edit both instructions on the scene model registration with
  JSON Patch at `/scenePromptParams/systemMessage` and
  `/scenePromptParams/imagePromptGenerationMessage`. The model's
  `/chat-params` endpoint still controls sampling and context size.
- Click **Draw Scene** beside the **Text** and **Image** tabs. It uses
  summaries and recent text, skips earlier images, and leaves both drafts
  untouched. The button is enabled when there is conversation text and the
  selected FLUX pipeline is ready. Image details save the prompt before
  expansion so **Recreate** can reuse it with the current slot settings.
- The [FLUX prompt upsampler](https://huggingface.co/AtomicChat/FLUX-3-Image-Klein-pup-Uncensored-GGUF)
  expands both typed prompts and Draw Scene prompts before encoding on
  FLUX.1, FLUX.2, and FLUX.3. Reference pixels go directly through the VAE.
  Edit the upsampler's system message and sampler in **Registered models →
  Model parameters**. Keep captions concise for the 512-token text encoders
  on FLUX.1 and FLUX.2.
- A **FLUX LoRA adapter** can target the active transformer. Choose a
  compatible GGUF or safetensors adapter and set **Adapter weight** (default
  1, zero disables it). The graph applies the adapter at inference.
  It accepts matching transformer projection names with GGUF A/B, PEFT A/B
  or Kohya down/up pairs. The same slot accepts dense LoKr safetensors
  with `lokr_w1` and `lokr_w2` matrices. These use **Adapter weight** directly,
  without LoRA rank scaling. Decomposed LoKr factors are unsupported.
  It also recognizes common Diffusers dev attention
  and MLP names and FLUX.1 modulation layers (`norm.linear`, `norm1.linear`
  and `norm1_context.linear`).
  Unmatched targets and incompatible dimensions raise an error. Change or
  clear the adapter when switching transformer families.

The transformer parameters include width, height, steps, schedule shift,
guidance scale and seed. Dimensions must be multiples of 16 from 64 to 1024.
A blank seed randomizes each image. FLUX.1 and FLUX.2 dev embed guidance
directly (defaults 3.5 and 4). Distilled FLUX.2 Klein and FLUX.3 default to
4 and 16 steps respectively with guidance 1. Both Klein Base families
default to 50 steps with guidance 4. **Graph capacity** sets the maximum
node count across the generation and memory-planning graphs. Start with
32,768 and increase it up to 262,144 for larger graphs. Higher values
reserve more host memory.

CLIP-L and the VAE automatically try the GPU and fall back to CPU if the
device is unavailable or allocation or execution fails. For the transformer
and main text encoder, set **GPU layers** to `-1` for automatic placement, `0` for CPU, or a
positive number to set the offload count. Automatic placement measures
the transformer workspace for the requested image size, prompt and
references before deciding how many layers to keep in VRAM.  However it may clash
with the size of your context.

The GPU can also run operations on weights streamed from system memory. Large dev
GGUFs can still use substantial system RAM and disk bandwidth.

The back end loads stages sequentially and reloads the selected chat model
on the next text turn.

#### Speech features

Assign each model a role in the model editor. Then open **Feature Slots** in
the settings drawer and choose the model you want for each stage. Choices
are saved as you change them. Clear a selection to turn that stage off and
select **Done** to close the dialog.

- **GoEmotion** scores the assistant text per sentence or per response.
  It can run on its own and also supplies scores to speech description rules.
- **T5 text encoder** embeds the speech description and sends the embeddings
  to Parler when a speech-description rule matches. Parler uses its built-in
  conditioning when there is no matching rule or no T5 encoder is selected.
- **Parler text to speech** generates audio for assistant responses. If
  absent, the app uses text chat.

Generated audio is cached in browser storage for the current conversation and
can be replayed after a page refresh. Deleting a message removes its audio.
Clearing the chat, loading another state, or clearing the site's browser data
removes the cached clips. Saved chat states contain the transcript and emotion
scores without the audio.

#### Chat Flow

The settings drawer shows **Chat Flow** when at least two chat models and a
GoEmotions encoder are registered. Add rules and arrange them in priority order.
Completed rules and ordering changes are saved as you edit. Each rule has
optional previous-model conditions, one or more emotion conditions, and a
destination chat model.

Chat Flow uses the latest assistant reply’s GoEmotions scores on a 0–100 scale.
In **Sentence** mode, BERT processes each distinct sentence once. Each scored
sentence counts equally in the average, including repeated sentences. Chat Flow
uses the same average you see when editing the reply. Hover over a sentence
to see its individual scores. If no sentence could be scored, Chat Flow keeps
the current model.

Select any number of previous models to match any one of them. Leave the field
empty to match any chat model. AND takes precedence over OR in the emotion
conditions. The first matching rule loads its destination for the next turn,
using that model’s saved defaults. For example, you can choose a model when
`(anger > 30 AND curiosity >= 17) OR joy <= 5`.

Rules with unavailable destinations are skipped. You can edit them in the dialog.

#### Registered model settings

- **Chat** has context, batching, generation, and sampling controls.
- **GoEmotions (BERT)** and **T5** each have their own context size, batch size,
  and micro-batch size.
- **Parler** adds temperature, top-K, min-P, seed, max tokens, and voice
  description rules to the context and batch controls. Set max tokens to `0` to
  use the model's generation limit. The available context also limits audio
  generation.

Open **Speech description rules** in a Parler model's **Model parameters**.
Rules compare GoEmotions percentages and run from top to bottom, with AND
evaluated before OR. In **Feature Slots**, **Encoder + TTS** controls whether
the first matching description applies to each sentence or the whole response.
Whole-response speech uses the average of the sentence scores when **GoEmotion**
is set to **Sentence**. Per-sentence speech shares one set of emotion scores
when **GoEmotion** is set to **Response**.

#### Chat turn settings

`application.yml` controls the in-memory turn cache and the worker pool for
resumable speech requests.

`llama.max-speech-contexts` caps simultaneous speech contexts on the server.
The default of `0` lets the model settings and GPU memory determine capacity.
The browser reads the cap from `/v1/application-settings`. When the server
refuses a clip at capacity, the browser retries it as another clip from the
same reply finishes.

```yaml
chat-turn:
  max-turns: 16
  retention: 1h
  cleanup-interval: 1m
  speech-worker-count: 4
```

The settings request establishes an HTTP session. Keep its session cookie
for every turn request, including previews, retries and cancellation. A page
reload or a dropped connection can resume work in the same session. Expiring
or invalidating the session cancels its pending work and clears its results.
The default `server.servlet.session.timeout` is one hour.

#### Frontend API connection

Spring supplies the browser's API settings at runtime from `application.yml`.
Override these values in each deployment's Spring config without rebuilding Vue.

```yaml
frontend:
  api-base-url: /v1/
  api-timeout: 3000000 # milliseconds, or 0 for no timeout
```

The default `/v1/` uses the same host and port as the page. If you deploy the
frontend separately, forward `/v1` from its host to Spring so the page can
fetch its runtime configuration and use the API. You can also set
`api-base-url` to a full public API URL when that origin allows browser
requests from the frontend. The configuration is loaded from
`/v1/application-settings` on the page's host in either case.

Vite forwards `/v1` to `http://127.0.0.1:8081` by default. If Spring listens
elsewhere during development, set `VITE_BACKEND_URL` when starting Vite or
in the corresponding Vite mode's env file. For example, with Spring on port
9000, run `VITE_BACKEND_URL=http://127.0.0.1:9000 npm run dev`.

### Building

Maven downloads Node.js 24 and npm into `target/frontend` for the frontend
build. Running npm commands directly requires a compatible Node.js on your PATH.

`-DcompileLlamaCpp=true` builds llama.cpp with Metal on macOS and CUDA on
other platforms. Install the Xcode command-line tools on macOS or the NVIDIA CUDA
Toolkit on Linux and Windows.

```sh
mvn install -DcompileLlamaCpp=true -DcompileJNI=true
```

The default, `-DcompileLlamaCpp=false`, reuses existing llama.cpp libraries
when building the JNI bridge.

### Cleaning

```
mvn clean -Dall=true
```

When "all" is set to true, native builds are also removed to skip front-end
(node_modules) include *skipFrontend* switch

### Testing

```
mvn verify -DcompileLlamaCpp=true -DcompileJNI=true
```

to skip front-end tests include *skipFrontend* switch

### Running Locally

Rebuild llama.cpp and the JNI bridge together after updates that change the
native interface.

```
mvn compile -DcompileLlamaCpp=true -DcompileJNI=true
```

To run the back-end simply execute:

```
mvn spring-boot:run
```

To run the front-end simply execute:

```
npm run dev
```

### Common issues

```
   No CMAKE_CUDA_COMPILER could be found.
   Tell CMake where to find the compiler by setting either the environment
   variable "CUDACXX" or the CMake cache entry CMAKE_CUDA_COMPILER to the full
   path to the compiler, or to the compiler name if it is in the PATH.
```

Simply locate the path for your "nvcc" executable and rerun the build after
setting "CUDACXX".

```bash
   export CUDACXX=/usr/local/cuda-13.0/bin/nvcc
```

--------------------------


