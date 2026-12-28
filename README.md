## Spring llama.cpp JNI

**Java backend · JaCoCo**

[![Java instruction coverage](.github/badges/jacoco.svg)][coverage]
[![Java branch coverage](.github/badges/branches.svg)][coverage]

**Vue and TypeScript frontend · Vite and Vitest**

[![Frontend line coverage](.github/badges/vitest-lines.svg)][coverage]
[![Frontend branch coverage](.github/badges/vitest-branches.svg)][coverage]
[![Frontend function coverage](.github/badges/vitest-functions.svg)][coverage]
[![Frontend statement coverage](.github/badges/vitest-statements.svg)][coverage]

[coverage]: https://github.com/ememisya/spring-llamacpp-jni/actions/workflows/coverage.yml

![](assets/sample_interface.png)

Enter a username to start a session. Each session gets an independent model
catalog, feature slots, Chat Flow rules, and inference queue. Spring starts a
separate Java process for the session's first JNI operation. This includes
token counting. The worker loads models on demand and can keep companion
speech models together. Spring stays in the parent process.

Each chat completion, encoder call, and speech generation uses a fresh
inference context. Prompt token counting uses the model's vocabulary and
chat template without allocating a context.

The speech slot supports Parler, Pocket TTS and Qwen3-TTS. See the
[projector and voice setup](#audio-projectors-and-voice-samples) for the latter two. Parler GGUF files
are available from the following repositories.

  * [mmwillet2/Parler_TTS_GGUF on Hugging Face](https://huggingface.co/mmwillet2/Parler_TTS_GGUF)
  * [ememisya/parler-tts-gguf on Hugging Face](https://huggingface.co/ememisya/parler-tts-gguf)

By running the models locally you own your data and preserve your privacy.

#### Session ownership and GPU sharing

**Use a trusted network or put access control in front of the container.**
Anyone who can reach the application can claim an active name, read the
session's work, and access the shared saved-state library. Names are
case-insensitive. The application does not verify who is typing them.

Entering the same name on another browser transfers the current workspace
and native worker. The old browser loses access immediately and returns to
the login screen on its next request or status check. Live browser updates
are debounced and held in server memory for takeover. After a network
interruption the browser retries the latest changes. If a transcript exceeds
32 MiB or an upstream proxy responds with HTTP 413, the browser retries
without generated audio, image pixels or image references. A notice tells
you when this happens. Use **Save State** to keep the full transcript with
its media. A proxy must allow enough space for the explicit save request.

Use **Settings → Profile settings** to set both display names and portraits.
The names appear below the avatars. An empty user display name falls back
to the session username shown at the top of **Settings**. The browser
crops JPEG, PNG or WebP files up to 5 MiB into 128-pixel square JPEGs.
**Save State** includes both pictures and display names. Loading a save
keeps the current username.

Use the arrow beside the message input to show memory and context usage.
Swipe left on the input bar to open the panel or right to close it.

**Settings → End Session** cancels outstanding turns and stops the worker.
After one hour of inactivity the server also releases the worker, even
with an open memory monitor. Closing a tab alone leaves the session
available for takeover until timeout. The working catalog persists under
the username. Save any conversation you want to keep before logging off.

Workers inherit the GPU visibility of the container. They share the device's
compute capacity and available VRAM. Each process has its own weights,
contexts and caches. The GGUF loader estimates GPU weight allocations for
the requested offload before loading. Other allocations can still race
that check. If a model cannot fit, retry after memory becomes available
or reduce offload or context size as appropriate. A speech failure can
leave a completed text reply without audio. If a native worker exits,
its handles are discarded and the next operation starts a fresh worker.

The container needs a Java runtime capable of starting child JVMs and
loopback connections. Only the parent listens for HTTP requests. The
worker connects to a temporary loopback socket using a one-time value
provided over its inherited input pipe. Keep all requests for a session
on the same Spring instance.

#### Model catalog and saved states

Open the settings drawer and choose **Add model**. Enter a display name, the
model role, and the path to the weights on the backend host. New registrations
default to `-1` for full GPU offload (automatic fitting for image models).
CPU is the fallback when no GPU is available. Set a positive layer count for
partial offload or `0` to explicitly request CPU execution. Choose **Load** to
switch chat models using the picker above **System Message**.

Under **Manage Settings**, open **Registered models** and select an entry.
Changes to the registration and its **Model parameters** are saved as you edit.
Choose **Done** to close the editor or **Delete model** to remove the
registration from the working catalog after confirmation.
The new layer count applies the next time the app uses that model.

**Save State** stores an independent copy in the server database. Leave the
name blank to use **Saved State #ID**. The date in the name field is a
placeholder. The dialog shows the current time separately.
In **Load State**, choose **Calendar** or **Detailed List**. Sort the list by
name or creation date, search by name, or filter by an inclusive date range.
Click a name in the list or the calendar entry's title to edit it in place.
Press Enter to save the change or Escape to cancel. Choose **Details** in
the Actions column or select a calendar entry to load or delete the state.

Loading restores the conversation, summaries, drafts, images, audio, theme,
language and volume in the current browser. It also replaces the current username's
working catalog, including registrations, parameters, voice samples, Feature
Slots and Chat Flow. Save any changes you want to keep before loading an
earlier state. You can load a state from another browser or computer connected
to the same server. The server still needs access to the model files at the
registered paths.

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
including the optional upsampler and adapter or checkpoint. Select a scene prompt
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
- With references attached, type `@` in the prompt and choose a thumbnail.
  Use ↑ and ↓ to browse, Enter or Tab to insert, and Esc to dismiss.
  The same picker works in the negative prompt. Click a mention to change it.
  For example, `Keep the house from @image1 and use the sky from @image2.`
  Numbers follow attachment order. Removing an image renumbers the others
  and marks its mentions as `@image?` until you replace or delete them.
- The app saves the IDs with the prompt. Before encoding, it converts them to
  [numbered images for FLUX.2](https://docs.bfl.ai/guides/usecases_editing_multi_image_compositing)
  or [ordinals for FLUX.3](https://github.com/black-forest-labs/flux-3-image-klein/blob/main/src/flux3/pup_prompts_external_vlm.json).
  FLUX.1 has a single reference. Describe the specific subject, style or
  background to take from each image. If prompt expansion changes the sequence
  of IDs, generation uses your original wording.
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

Select a generated image to view the prompt, settings and references or
choose **Download image** to save the PNG. If the upsampler changed the
prompt, the final prompt appears first and the original appears below it.
**Recreate** copies the original inputs and attachment mode to an editable Image draft
when the current pipeline supports that mode. Press Enter to submit it.
**Parameters** opens the original
transformer's current settings while it remains registered. The browser caches
the PNG and references in IndexedDB and includes them in **Save State**.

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
  selected FLUX pipeline is ready. `POST /v1/chat/turns/{turnId}/image`
  returns a JSON object with `imagePng` (base64 PNG) and `prompt` (final
  prompt). Reconnecting to the same turn returns both values together.
- The [FLUX prompt upsampler](https://huggingface.co/AtomicChat/FLUX-3-Image-Klein-pup-Uncensored-GGUF)
  expands both typed prompts and Draw Scene prompts before encoding on
  FLUX.1, FLUX.2, and FLUX.3. Reference pixels go directly through the VAE.
  Edit the upsampler's system message and sampler in **Registered models →
  Model parameters**. Keep captions concise for the 512-token text encoders
  on FLUX.1 and FLUX.2.
- **FLUX LoRA, LoKr or checkpoint** accepts a compatible GGUF or safetensors
  file. Set **Adapter weight** in the registration (default 1, zero disables it).
  For example, select a FLUX.2 Klein or Klein Base 9B GGUF as the transformer
  and a matching 9B checkpoint in this optional slot. The selected transformer
  still controls the encoder and sampling settings. At full strength, use the
  steps and guidance recommended for the checkpoint.
  A full checkpoint must match every transformer tensor by name and shape.
  Weight 1 uses the checkpoint alone. Weight 0.5 averages all weights,
  including biases and normalization scales. Blending happens in chunks
  during loading, using the transformer's storage types. Neither file changes.
  A full-strength GGUF with matching names can load directly.
- The graph applies LoRA and LoKr updates at inference.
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
- **Text-to-Speech** selects the voice model for assistant replies. Choose
  a **Speech model** or clear it for text-only replies. The encoder field
  changes with the speech model. Parler uses an optional T5 encoder, while
  Pocket TTS and Qwen3-TTS each require a matching mmproj registration.
  Each encoder selection is remembered when you switch speech models.

##### Audio projectors and voice samples

1. In **Add model**, register the main GGUF as **Pocket TTS** or **Qwen3-TTS**.
   Leave **GPU layers** at `-1` for full offload.
2. Use **Add model** again to register the companion GGUF as **Pocket TTS mmproj**
   or **Qwen3-TTS mmproj**. The projector uses the GPU when available.
3. In **Feature Slots → Text-to-Speech**, choose the speech model and confirm
   its mmproj selection. The first registration for each projector role fills
   the corresponding empty slot. You can reuse one projector across voices.
4. Expand **Model load order** in the same section. **mmproj + TTS** releases
   GoEmotion before loading the speech pair together. **Concurrent** keeps
   GoEmotion in memory alongside both files when classification is enabled.
   GoEmotion scores do not control the voice of either projected model.

| Role | Main model | Audio projector |
| --- | --- | --- |
| Qwen3-TTS | [Qwen3-TTS-12Hz-1.7B-Base-Q8_0.gguf](https://huggingface.co/ggml-org/Qwen3-TTS-12Hz-1.7B-Base-GGUF/blob/main/Qwen3-TTS-12Hz-1.7B-Base-Q8_0.gguf) | [mmproj-Qwen3-TTS-12Hz-1.7B-Base-Q8_0.gguf](https://huggingface.co/ggml-org/Qwen3-TTS-12Hz-1.7B-Base-GGUF/blob/main/mmproj-Qwen3-TTS-12Hz-1.7B-Base-Q8_0.gguf) |
| Pocket TTS | [pocket-tts-en.gguf](https://huggingface.co/EryriLabs/pocket-tts-GGUF/blob/main/pocket-tts-en.gguf) | [mmproj-pocket-tts-en.gguf](https://huggingface.co/EryriLabs/pocket-tts-GGUF/blob/main/mmproj-pocket-tts-en.gguf) |

In the main speech model’s **Model parameters**, use **Upload sample** to
attach a WAV or MP3 recording you have permission to use. The database keeps the original file (up to 10 MiB). The native
decoder uses up to the first 30 seconds and converts it to 24 kHz mono.
You can preview, replace or remove the recording under the same model.

Each working registration owns its own recording. **Save State** copies
the recording into the saved state. **Load State** restores a separate working
copy along with the model and projector selections. Replacing the current sample
leaves earlier states unchanged. Deleting a state removes its copies.

Qwen3-TTS Base supports automatic language selection and can synthesize
without a recording. For Pocket TTS, use a recording such as
[Kyutai's default voice](https://huggingface.co/kyutai/tts-voices/blob/main/unmute-prod-website/default_voice.wav)
unless the projector contains an embedded voice.
[Kyutai's Pocket TTS](https://huggingface.co/kyutai/pocket-tts) and the
[EryriLabs GGUF conversion](https://huggingface.co/EryriLabs/pocket-tts-GGUF)
are distributed under CC BY 4.0.

##### Speech playback

All three engines support sentence and whole-response playback. The app uses
24 kHz mono for Pocket and Qwen and 44.1 kHz mono for Parler. For models
with an audio projector, **Single WAV** combines clips in playback order
on the server.

Use the waveform button on a text message to create or recreate its audio
with the current speech model and settings. This works for both your messages
and the assistant's replies. The button changes to Stop during generation.
The previous recording stays available if generation fails or you cancel.

Generated audio is cached in browser storage for the current conversation and
can be replayed after a page refresh. Deleting a message removes its audio.
Clearing the chat, loading another state, or clearing the site's browser data
removes the cached clips. Saved states keep their own copies of generated clips,
emotion scores and voice recordings.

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
- **Pocket TTS** and **Qwen3-TTS** have a seed, context and batch sizes, and a maximum audio frame
  count. Leave the frame limit at `0` to let the model finish each clip.
  Both generate 12.5 frames per second and start with one context.
  Concurrent clips share the backbone and projector weights. Each clip has
  its own audio graph and context.

Clear **RNG Seed** to draw a fresh seed for each generation. An explicit
seed, including zero, stays fixed. The API represents a cleared seed as `-1`.

For concurrent speech, choose **Context count** or **GPU memory target**.
The target is total device usage in MiB. The app checks available memory
after loading shared weights and estimates the additional memory per clip.
For models with a projector, the estimate counts shared weights once and
reserves context, compute buffers and decoder workspace per clip. The app always allows at least one
attempt, so a low target can still require more VRAM than specified.

Open **Speech description rules** in a Parler model's **Model parameters**.
Rules compare GoEmotions percentages and run from top to bottom, with AND
evaluated before OR. In **Feature Slots**, **Text-to-Speech** controls whether
the first matching description applies to each sentence or the whole response.
Whole-response speech uses the average of the sentence scores when **GoEmotion**
is set to **Sentence**. Per-sentence speech shares one set of emotion scores
when **GoEmotion** is set to **Response**. **Recreate audio** shows progress
on the selected message, including bold text for finished sentence clips.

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

Call `POST /v1/session` with a JSON body such as `{"username":"Alex"}`
before loading application settings. Send the session cookie with every API
request, including previews, retries and cancellation. `GET /v1/session`
reports the current identity without starting a session. `DELETE /v1/session`
ends it. The default `server.servlet.session.timeout` is one hour. A background
check runs every 15 seconds so passive status checks and open event streams
cannot keep an idle worker alive. The turn cache limit is shared across
sessions. Each session runs its own serial inference queue.

#### Frontend API connection

Spring supplies the browser's API settings at runtime from `application.yml`.
Override these values in each deployment's Spring config without rebuilding Vue.

```yaml
frontend:
  api-base-url: /v1/
  api-timeout: 3000000 # milliseconds, or 0 for no timeout
```

The default `/v1/` uses the same host and port as the page. If you deploy the
frontend separately, forward `/v1` from its host to Spring through a same-origin
proxy. This keeps login, application settings, inference and event streams on
the same servlet cookie. The frontend loads `/v1/session` and
`/v1/application-settings` on the page's host.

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

The native build uses local sources. The JNI layer uses the bundled
llama.cpp backbones and runs the additional inference stages with ggml.
Shared weight loading and graph execution live in `src/native/src/util`.

All speech engines call `generateSpeech` with typed options. JNI checks the
requested representation against the GGUF architecture before creating a
context. Rebuild llama.cpp and JNI together when upgrading from the old
speech interface with `mvn compile -DcompileLlamaCpp=true -DcompileJNI=true`.

Under `src/native/src/tts`, each directory handles one stage of speech synthesis.

| Directory | Responsibility |
| --- | --- |
| `audio` | Decode WAV and MP3 recordings, resample, compute mel features, trim silence and encode PCM |
| `conditioning` | Load the audio projector and compute speaker embeddings |
| `generation` | Generate delayed codebooks, continuous latents or semantic and residual codes |
| `codec` | Encode reference audio with Mimi and reconstruct waveforms from audio codes or latents |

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

The test suite uses bundled fixtures and synthetic samples. No external model
downloads or voice recordings are required.

For a fresh Java coverage report with existing llama.cpp libraries, run
`mvn -Djacoco.append=false -DcompileJNI=true -DskipFrontend=true test`.
Run `npm run test:coverage` for Vue and TypeScript coverage. Open
`target/site/jacoco/index.html` and `target/site/vitest/index.html` for
per-file results. The worker tests use local loopback sockets. Their
simulated inference calls and device memory readings do not require a GPU.

The [coverage workflow][coverage] runs on Linux for pull requests and pushes
to `main`. It updates both sets of badges on `main`. To run the macOS build
and tests, open [macOS Metal build](https://github.com/ememisya/spring-llamacpp-jni/actions/workflows/macos-metal.yml)
in GitHub Actions and select **Run workflow**.

### Running Locally

Start this version with a fresh database. The application does not migrate
settings from the previous schema. To keep an existing database intact, set
`SPRING_DATASOURCE_URL` to a new H2 file before starting the server.

```sh
export SPRING_DATASOURCE_URL='jdbc:h2:file:./profiles.db;MODE=MariaDB;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE'
```

Model registrations link to ordered lists of summary, scene prompt, speech
and FLUX profiles. The first profile in each list is active. A saved state
can share these rows with the working catalog. Editing settings replaces the
active link, so earlier saves keep their settings. Deleting a registration
removes its links and leaves the profile rows intact.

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


