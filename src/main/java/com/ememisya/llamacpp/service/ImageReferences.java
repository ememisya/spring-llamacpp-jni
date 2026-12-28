package com.ememisya.llamacpp.service;

import com.ememisya.llamacpp.domain.FluxParams;
import com.ememisya.llamacpp.domain.ModelPurpose;
import com.ememisya.llamacpp.model.ImageRequest;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Decode a bounded set of ordered reference images for VAE conditioning. */
final class ImageReferences {
    /** VAE patch edge in input pixels. */
    private static final int PATCH = 16;
    /** Combined pixel budget across references. */
    private static final int PIXELS = 512 * 512;
    /** One-based editor IDs. Ignore email addresses and longer handles. */
    private static final Pattern MENTION = Pattern.compile(
            "(?<![\\p{L}\\p{N}_@])@image([0-9]+(?![\\p{L}\\p{N}_])|\\?)", Pattern.CASE_INSENSITIVE);
    /** FLUX.3 uses ordinals for references in ordinary editing instructions. */
    private static final List<String> ORDINALS = List.of("first", "second", "third", "fourth", "fifth",
            "sixth", "seventh", "eighth", "ninth", "tenth");

    /** Static utility. */
    private ImageReferences() {
    }

    /**
     * @param prompt typed or expanded caption
     * @return attachment numbers in mention order, including repeated mentions
     */
    static List<String> mentions(final String prompt) {
        return MENTION.matcher(prompt).results().map(match -> match.group(1)).toList();
    }

    /**
     * Resolve editor IDs before tokenization. The VAE receives the original attachment order.
     * @param prompt positive or negative prompt
     * @param version FLUX family
     * @param count number of attached references
     * @return model-facing prompt
     */
    static String resolve(final String prompt, final int version, final int count) {
        return MENTION.matcher(prompt).replaceAll(match -> {
            final String id = match.group(1);
            if (id.equals("?") || id.startsWith("0") || id.length() > 2 || Integer.parseInt(id) > count) {
                throw new IllegalArgumentException("Missing reference for " + match.group());
            }
            return switch (version) {
                case 1 -> "the reference image";
                case 3 -> "the " + ORDINALS.get(Integer.parseInt(id) - 1) + " image";
                default -> "image " + id;
            };
        });
    }

    /**
     * Validate the selected transformer before decoding any attachments.
     * Only an explicit image-to-image request fills the denoising grid.
     *
     * @param request prompt, attachment mode and ordered input images
     * @param purpose transformer registration
     * @param params output dimensions for image-to-image
     * @return VAE inputs
     */
    static int[][] prepare(final ImageRequest request, final ModelPurpose purpose, final FluxParams params) {
        final var images = request.references();
        final int limit = purpose.maxInputImages();
        if (images.size() > limit) {
            throw new IllegalArgumentException(limit == 1
                    ? "FLUX.1 accepts one reference image"
                    : "The selected FLUX model accepts up to " + limit + " reference images");
        }
        if (request.imageToImage()) {
            if (purpose.fluxVersion() == 3) {
                throw new IllegalArgumentException("FLUX.3 accepts references only. Choose FLUX.1 or FLUX.2 for image-to-image");
            }
            return new int[][] {pixels(images.get(0), 0, params.width(), params.height())};
        }
        return decode(images);
    }

    /**
     * @param images request images, without data URL prefixes
     * @return one array per reference, each starting with width and height
     */
    private static int[][] decode(final List<String> images) {
        final int[][] result = new int[images.size()][];
        for (int i = 0; i < images.size(); i++) {
            result[i] = pixels(images.get(i), PIXELS / images.size(), 0, 0);
        }
        return result;
    }

    /**
     * @param image base64-encoded image
     * @param budget target pixels for this reference
     * @param targetWidth fixed width or zero for a reference
     * @param targetHeight fixed height or zero for a reference
     * @return patch-aligned RGB pixels and dimensions
     */
    private static int[] pixels(final String image, final int budget, final int targetWidth, final int targetHeight) {
        final byte[] bytes = Base64.getDecoder().decode(image);
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            final var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("Invalid reference image");
            }
            final var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                final int w = reader.getWidth(0);
                final int h = reader.getHeight(0);
                if (!(reader.getFormatName().equalsIgnoreCase("PNG") || reader.getFormatName().equalsIgnoreCase("JPEG"))
                        || w < 1 || h < 1 || (long) w * h > 16777216) {
                    throw new IllegalArgumentException("Use JPEG or PNG references of up to 16 megapixels");
                }
                final double scale = Math.min(1, Math.min(1024.0 / Math.max(w, h), Math.sqrt((double) budget / (w * h))));
                final int width = targetWidth > 0 ? targetWidth : PATCH * Math.max(1, (int) (w * scale) / PATCH);
                final int height = targetHeight > 0 ? targetHeight : PATCH * Math.max(1, (int) (h * scale) / PATCH);
                final var rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                final var graphics = rgb.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    final double fill = Math.max((double) width / w, (double) height / h);
                    final int cropW = Math.max(1, (int) Math.round(width / fill));
                    final int cropH = Math.max(1, (int) Math.round(height / fill));
                    final int x = (w - cropW) / 2;
                    final int y = (h - cropH) / 2;
                    graphics.drawImage(reader.read(0), 0, 0, width, height, x, y, x + cropW, y + cropH, Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                final int[] pixels = new int[2 + width * height];
                pixels[0] = width;
                pixels[1] = height;
                return rgb.getRGB(0, 0, width, height, pixels, 2, width);
            } finally {
                reader.dispose();
            }
        } catch (final IOException error) {
            throw new IllegalArgumentException("Invalid image reference", error);
        }
    }
}
