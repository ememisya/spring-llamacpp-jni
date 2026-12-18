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
path to a GGUF file on the backend host, the GPU-layer count, and the model's
role. Use `0` for CPU only or `-1` to offload all layers. Choose **Load** to
switch chat models using the picker above **System Message**.

Under **Manage Settings**, open **Registered models** and select an entry.
Changes to the registration and its **Model parameters** are saved as you edit.
Choose **Done** to close the editor or **Delete model** to remove the
registration and its model defaults after confirmation.
The new layer count applies the next time the app uses that model.

**Save state** creates a restore point. Each restore point
owns its database records. **Load state** replaces the working configuration
and transcript with those values, including saved GGUF paths and GPU layers.
The GGUF files still need to be available at the saved paths.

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


