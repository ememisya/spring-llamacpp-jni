package com.ememisya.llamacpp.model;

import com.ememisya.llamacpp.domain.ModelPurpose;

/**
 * Model settings supplied by the catalog form.
 *
 * @param label display label
 * @param path path to the model file on the server
 * @param gpuLayers number of layers to offload, or -1 for all
 * @param purpose application feature
 */
public record ModelEntryRequest(String label, String path, Integer gpuLayers, ModelPurpose purpose) {
}
