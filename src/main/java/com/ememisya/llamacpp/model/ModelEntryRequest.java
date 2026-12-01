package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ModelEntry.Purpose;

/**
 * Model settings supplied by the catalog form.
 *
 * @param label display label
 * @param path path to the GGUF file on the server
 * @param gpuLayers number of layers to offload, or -1 for all
 * @param purpose application feature
 */
public record ModelEntryRequest(String label, String path, Integer gpuLayers, Purpose purpose) {
}
