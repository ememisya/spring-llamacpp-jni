## Spring llama.cpp JNI

![](assets/sample_interface.png)

The application keeps one model in native memory at a time. Each inference
request identifies its model by catalog ID, so the chat selection stays
available while the backend loads encoder or speech models.  This is done to
keep the application memory footprint small so that it can run on common gaming
desktops and laptops with CUDA capable NVIDIA cards.

Parler-TTS GGUF files are available from:

  * [mmwillet2/Parler_TTS_GGUF on Hugging Face](https://huggingface.co/mmwillet2/Parler_TTS_GGUF)
  * [ememisya/parler-tts-gguf on Hugging Face](https://huggingface.co/ememisya/parler-tts-gguf)

By running the models locally you own your data and preserve your privacy.

#### Model catalog and saved chats

Open the settings drawer and choose **Add model**. Enter a display name, the
path to a GGUF file on the backend host, the GPU-layer count, and the model's
role. Use `0` for CPU only or `-1` to offload all layers. Choose **Load** to
switch chat models using the picker above **System Message**.

Under **Manage Settings**, open **Registered models** and select an entry to 
configure **Model parameters** and select **Save model**, or choose
**Delete model** and confirm to remove the registration and its model defaults.
The new layer count applies the next time the app uses that model.

**Save state** creates a restore point. Each restore point
owns its database records. **Load state** replaces the working configuration
and transcript with those values, including saved GGUF paths and GPU layers.
The GGUF files still need to be available at the saved paths.

#### Speech features

Assign each model a role in the model editor. Then open **Feature Slots** in
the settings drawer, choose the model you want for each stage, and select
**Save feature slots**. Clear a selection to turn that stage off.

- **GoEmotions encoder** classifies the assistant response. Its scores
  determine the emotion used in the speech description. If absent, the
  description uses `happy`.
- **T5 text encoder** embeds the speech description and sends the embeddings
  to Parler. If absent, Parler uses its own conditioning.
- **Parler text to speech** generates audio for assistant responses. If
  absent, the app uses text chat.

Generated audio for the current conversation stays in the browser.

#### Chat Flow

The settings drawer shows **Chat Flow** when at least two chat models and a
GoEmotions encoder are registered. Add rules, arrange them in priority order,
and select **Save rules**. Each rule has optional previous-model conditions,
one or more emotion conditions, and a destination chat model.

Chat Flow classifies the latest assistant reply on a 0–100 percentage scale.
Select any number of previous models to match any one of them. Leave the field
empty to match any chat model. AND takes precedence over OR in the emotion
conditions. The first matching rule loads its destination for the next turn,
using that model’s saved defaults. For example, you can choose a model when
`(anger > 30 AND curiosity >= 17) OR joy <= 5`.

Rules with unavailable destinations are skipped and can
be fixed edited in the dialog.

#### Registered model settings

- **Chat** has context, batching, generation, and sampling controls.
- **GoEmotions (BERT)** and **T5** each have their own context size, batch size,
  and micro-batch size.
- **Parler** adds temperature, top-K, min-P, seed, max tokens, and voice
  description to the context and batch controls. Set max tokens to `0` to
  use the model's generation limit. The available context also limits audio
  generation. Use `${emotion}` in the description to insert the detected
  emotion, or clear the description to skip T5 conditioning.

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
`/v1/frontend-config` on the page's host in either case.

Vite forwards `/v1` to `http://127.0.0.1:8081` by default. If Spring listens
elsewhere during development, set `VITE_BACKEND_URL` when starting Vite or
in the corresponding Vite mode's env file. For example, with Spring on port
9000, run `VITE_BACKEND_URL=http://127.0.0.1:9000 npm run dev`.

### Building

```
mvn install -DcompileLlamaCpp=true -DcompileJNI=true
```

### Cleaning

```
mvn clean -Dall=true
```

When "all" is set to true, native builds are also removed to skip front-end
(node_modules) include *skipFrontend* switch

### Testing

```
mvn verify
```

to skip front-end tests include *skipFrontend* switch

### Running Locally

Rebuild the JNI bridge with `mvn compile -DcompileJNI=true` when upgrading an
existing build that already has llama.cpp compiled.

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


