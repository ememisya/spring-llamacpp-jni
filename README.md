## Spring llama.cpp JNI

![](assets/sample_interface.png)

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

### Running Locally

To run the back-end simply execute:

```
mvn spring-boot:run
```

To run the front-end simply execute:

```
npm run dev
```

### Model slots and speech features

This application only keeps a single model in memory at a time.  It will load
and unload models throughout the chat-flow.  It was built to be locally runnable
on an average laptop/pc with an NVIDIA card.

Models are configured as parallel lists under `llama` in
`src/main/resources/application.yml`. A model's zero-based slot is its position
in those lists: slot `0` is the first item, slot `1` is the second, and so on.
Keep each path, label, GPU-layer count, and feature-slot number pointed at the
intended model.

```yaml
llama:
  model-path:
    - /models/chat-model.gguf
    - /models/goemotions-bert.gguf
    - /models/flan-t5-large.gguf
    - /models/parler-tts.gguf
  model-label:
    - Chat model
    - GoEmotions BERT
    - FLAN-T5
    - Parler TTS
  gpu-layers:
    - 32 # slot 0: chat model
    - 0  # slot 1: BERT
    - 0  # slot 2: T5
    - 24 # slot 3: Parler
  feature-slots:
    bert-encoder-slot: 1
    t5-encoder-slot: 2
    tts-model-slot: 3
  tts-description: 'Thomas speaks moderately slowly in a ${emotion} tone with emphasis and high quality audio.'
```

Use paths for the GGUF files you have installed. `gpu-layers` sets how many
layers of each model to offload to the GPU; adjust the example values for the
model architecture and available VRAM. `model-path` and `gpu-layers` must have
the same number of entries. Keep `model-label` in the same order and provide
one label per model so the UI names each slot clearly. If a label is omitted,
the model list falls back to a `#<slot>` label.

The feature-slot values are zero-based indexes into these lists, not separate
model IDs. In the example, BERT is slot 1, T5 is slot 2, and Parler is slot 3.
The chat model is initially loaded from slot 0. When a feature is used, the
backend temporarily loads the configured feature model and then restores the
model slot that was selected before the chat request.

The chat flow uses configured speech features in this order:

- **`bert-encoder-slot`**: classify the generated assistant response with the
  GoEmotions model. Its scores determine the emotion word used in the T5
  description. The classifier appears in the assistant bubble while editing
  that message. If BERT is unset, the description uses `happy` and no
  classifier is attached to the message.
- **`t5-encoder-slot`**: encode the description in `tts-description` and pass
  those embeddings to Parler. The `${emotion}` placeholder is replaced with
  the selected emotion. If T5 is unset, Parler runs without external
  embeddings.
- **`tts-model-slot`**: generate audio from the assistant response with Parler.
  The generated audio is attached to the assistant message and plays
  automatically. If the Parler slot is unset, the assistant response is shown
  as text and the BERT/T5/Parler speech pipeline is skipped.

All three slots are optional. If `tts-description` is omitted, the backend's
default description template is used. The frontend reads the current feature
slots and description from `GET /v1/chat/application-config`.

Parler-TTS GGUF files are available from:

  * [mmwillet2/Parler_TTS_GGUF on Hugging Face](https://huggingface.co/mmwillet2/Parler_TTS_GGUF)
  * [ememisya/parler-tts-gguf on Hugging Face](https://huggingface.co/ememisya/parler-tts-gguf)


### Parler context and sampling settings

Configure optional Parler overrides under `llama.tts-settings`.

```yaml
llama:
  feature-slots:
    tts-model-slot: 3
  tts-settings:
    context-length: 4096
    batch-size: 512
    u-batch-size: 128
    temperature: 1.0
    top-k: 150
    min-p: 0.05
    rng-seed: 42
    max-tokens: 0
```

These are the context, batch, and sampler settings the TTS decoder reads
from a TTS request. Set a value here to override that field for browser and
API requests. Omit or comment out a field to use the Chat Settings value or
the value supplied by the API caller.  This is a good idea because rarely
will the values match a TTS model and the chat model.

- `context-length` sets the context size for spoken text and audio decoder
  steps.
- `batch-size` (`n_batch`) limits how many spoken-text tokens Parler submits
  per prompt-processing call. llama.cpp caps it at the effective context size.
- `u-batch-size` (`n_ubatch`) limits how many of those tokens llama.cpp
  processes together and affects the size of its reserved compute buffers.
  llama.cpp caps it at the effective batch size. Both settings take positive
  integers.
- `temperature` controls how strongly the sampler favors higher-scoring tokens.
- `top-k` keeps up to that many candidates per audio codebook. A value at or
  above the candidate count leaves all eligible candidates in the pool.
- `min-p` filters candidates whose probability is below the specified fraction
  of the most likely candidate's probability. Use a value between 0 and 1,
  exclusive, or use `0` to turn off the filter.
- `rng-seed` sets the random seed for audio token sampling.

After prompt processing, Parler advances one autoregressive step at a time,
with one token per codebook packed into each step. The DAC converts the
resulting aligned frames to PCM in a separate graph.

Set `max-tokens` to a positive number to cap audio decoder steps, or use
`0` to select the Parler GGUF’s generation limit. Both are bounded by the
context space available after the spoken text. Direct API callers can
request the model limit by sending `maxTokens: 0` to the TTS endpoint.

### Testing

```
mvn verify
```

to skip front-end tests include *skipFrontend* switch

#### Common issues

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


