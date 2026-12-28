package com.ememisya.llamacpp.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

/** One registration's recording, independently owned even in saved chats. */
@Entity
public class VoiceSample {

    /** Maximum size of the original audio file. */
    public static final int MAX_BYTES = 10 * 1024 * 1024;

    /** Persistent reference used by speech settings. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** User-visible recording name. */
    @Column(nullable = false)
    private String name;

    /** Media type detected from the file. */
    @Column(nullable = false)
    private String mediaType;

    /** Original recording, decoded only for inference or preview. */
    @Lob
    @Column(nullable = false)
    @JsonIgnore
    private byte[] audio;

    /** Required by JPA. */
    protected VoiceSample() { }

    /**
     * @param name name of the recording
     * @param audio original WAV or MP3 data
     */
    public VoiceSample(final String name, final byte[] audio) {
        if (name == null || name.isBlank() || name.strip().length() > 255) {
            throw new IllegalArgumentException("Enter a sample name of up to 255 characters");
        }
        if (audio.length < 4 || audio.length > MAX_BYTES) {
            throw new IllegalArgumentException("Select a WAV or MP3 file of up to 10 MiB");
        }
        this.name = name.strip();
        this.mediaType = detectType(audio);
        this.audio = audio;
    }

    /**
     * @param data uploaded audio
     * @return validated playback media type
     */
    private static String detectType(final byte[] data) {
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') {
            try (var stream = AudioSystem.getAudioInputStream(new ByteArrayInputStream(data))) {
                if (stream.getFrameLength() > 0 && stream.readNBytes(stream.getFormat().getFrameSize()).length > 0) {
                    return "audio/wav";
                }
            } catch (IOException | UnsupportedAudioFileException | IllegalArgumentException exception) {
                throw new IllegalArgumentException("Invalid WAV sample", exception);
            }
        } else if (hasAudioFrame(data)) {
            return "audio/mpeg";
        }
        throw new IllegalArgumentException("Select a WAV or MP3 voice sample");
    }

    /**
     * @param data uploaded audio
     * @return whether the optional ID3 tag is followed by an MPEG Layer III frame
     */
    private static boolean hasAudioFrame(final byte[] data) {
        int offset = 0;
        if (data.length >= 10 && data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
            for (int i = 6; i < 10; i++) {
                if (data[i] < 0) {
                    return false;
                }
                offset = offset * 128 + data[i];
            }
            offset += 10;
        }
        if (offset + 24 > data.length) {
            return false;
        }
        final int version = data[offset + 1] >> 3 & 3;
        final int bitrate = data[offset + 2] >> 4 & 15;
        return data[offset] == -1 && (data[offset + 1] & 0xe6) == 0xe2 && version != 1
                && bitrate > 0 && bitrate < 15 && (data[offset + 2] & 12) != 12;
    }

    /** @return a new entity with its own copy of the original recording */
    public VoiceSample copy() {
        final VoiceSample result = new VoiceSample();
        result.name = name;
        result.mediaType = mediaType;
        result.audio = audio.clone();
        return result;
    }

    /** @return sample identifier */
    public Long getId() {
        return id;
    }

    /** @return display name */
    public String getName() {
        return name;
    }

    /** @return detected content type */
    public String getMediaType() {
        return mediaType;
    }

    /** @return stored audio for inference or preview */
    public byte[] audio() {
        return audio;
    }
}
