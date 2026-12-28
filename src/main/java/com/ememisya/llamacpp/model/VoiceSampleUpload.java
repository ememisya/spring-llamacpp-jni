package com.ememisya.llamacpp.model;

/**
 * @param name display name
 * @param audio base64-encoded WAV or MP3
 */
public record VoiceSampleUpload(String name, String audio) { }
