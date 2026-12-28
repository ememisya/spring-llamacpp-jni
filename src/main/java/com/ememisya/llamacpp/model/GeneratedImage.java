package com.ememisya.llamacpp.model;

/**
 * The image and caption are cached together so a retry sees the same expansion.
 * @param imagePng base64 encoded PNG
 * @param prompt final positive prompt, retaining editable reference markers
 */
public record GeneratedImage(String imagePng, String prompt) { }
