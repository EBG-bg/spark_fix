package dev.codex.spark_fix;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Small PNG exports from the vanilla skin UV layout. No renderer or GL context is needed. */
final class CollectedPlayerImages {
    static final int HEAD_SIZE = 96;
    static final int FACE_SIZE = 8;
    static final int MAX_PNG_BYTES = 256 * 1024;
    static final int MAX_SKIN_PNG_BYTES = 2 * 1024 * 1024;

    private CollectedPlayerImages() { }

    static byte[] head(byte[] skinPng) throws IOException {
        BufferedImage skin = readSkin(skinPng);
        BufferedImage head = new BufferedImage(HEAD_SIZE, HEAD_SIZE, BufferedImage.TYPE_INT_ARGB);
        // Orthographic view looking down at the front/right of a cube. Draw the
        // top and side before the front so shared edge pixels have no seams.
        paint(head, skin, 8, 0, 40, 0, 1.09, 24, 8, 54, 10, -18, 20);
        paint(head, skin, 16, 8, 48, 8, 0.72, 60, 38, 18, -20, 0, 52);
        paint(head, skin, 8, 8, 40, 8, 0.94, 6, 28, 54, 10, 0, 52);
        return png(head);
    }

    static byte[] tabFace(int[] skin, int width, boolean showHat) throws IOException {
        BufferedImage face = new BufferedImage(FACE_SIZE, FACE_SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < FACE_SIZE; y++) {
            for (int x = 0; x < FACE_SIZE; x++) {
                int pixel = skin[(8 + y) * width + 8 + x];
                if (showHat) pixel = overlay(pixel, skin[(8 + y) * width + 40 + x]);
                face.setRGB(x, y, pixel);
            }
        }
        return png(face);
    }

    private static void paint(BufferedImage target, BufferedImage skin, int baseX, int baseY, int hatX, int hatY,
                              double light, double x0, double y0, double ux, double uy, double vx, double vy) {
        int scale = skin.getWidth() / 64;
        int faceSize = 8 * scale;
        double determinant = ux * vy - uy * vx;
        // Rasterize in screen space: nearest-neighbor skin pixels, subpixel sampling
        // is unnecessary for the intentionally pixelated Minecraft head.
        for (int y = 0; y < HEAD_SIZE; y++) {
            for (int x = 0; x < HEAD_SIZE; x++) {
                double dx = x + 0.5 - x0, dy = y + 0.5 - y0;
                double u = (dx * vy - dy * vx) / determinant;
                double v = (ux * dy - uy * dx) / determinant;
                if (u < 0 || u > 1 || v < 0 || v > 1) continue;
                int ix = Math.min(faceSize - 1, (int) (faceSize * u)), iy = Math.min(faceSize - 1, (int) (faceSize * v));
                int pixel = skin.getRGB(baseX * scale + ix, baseY * scale + iy) | 0xFF000000;
                pixel = overlay(pixel, skin.getRGB(hatX * scale + ix, hatY * scale + iy));
                int r = Math.min(255, (int) ((pixel >> 16 & 255) * light));
                int g = Math.min(255, (int) ((pixel >> 8 & 255) * light));
                int b = Math.min(255, (int) ((pixel & 255) * light));
                target.setRGB(x, y, 0xFF000000 | r << 16 | g << 8 | b);
            }
        }
    }

    private static int overlay(int base, int hat) {
        int a = hat >>> 24;
        if (a == 0) return base;
        if (a == 255) return hat;
        int r = ((base >> 16 & 255) * (255 - a) + (hat >> 16 & 255) * a) / 255;
        int g = ((base >> 8 & 255) * (255 - a) + (hat >> 8 & 255) * a) / 255;
        int b = ((base & 255) * (255 - a) + (hat & 255) * a) / 255;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    static boolean skinSize(int width, int height) {
        return (width == 64 || width == 128 || width == 256 || width == 512) && (height == width || height == width / 2);
    }

    static byte[] skinPng(int[] pixels, int width, int height) throws IOException {
        if (!skinSize(width, height)) throw new IOException("Unsupported loaded skin dimensions");
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        return png(image);
    }

    static byte[] checkedSkin(byte[] png) throws IOException {
        // Validate dimensions and length before invoking the PNG decoder.
        if (png.length < 33 || png.length > MAX_SKIN_PNG_BYTES || intAt(png, 0) != 0x89504e47
                || intAt(png, 4) != 0x0d0a1a0a || intAt(png, 8) != 13 || intAt(png, 12) != 0x49484452
                || !skinSize(intAt(png, 16), intAt(png, 20))) {
            throw new IOException("Expected a Minecraft skin PNG (64, 128, 256 or 512 pixels wide)");
        }
        return png;
    }

    static byte[] normalizedSkinPng(byte[] png) throws IOException {
        BufferedImage skin = ImageIO.read(new ByteArrayInputStream(checkedSkin(png)));
        if (skin == null) throw new IOException("Could not decode Minecraft skin PNG");
        int width = skin.getWidth();
        int height = skin.getHeight();
        if (height == width) return png;
        // Upgrade legacy W x (W/2) skins to W x W so PlayerModel 2nd-layer hat UVs align cleanly.
        BufferedImage normalized = new BufferedImage(width, width, BufferedImage.TYPE_INT_ARGB);
        int half = width / 2;
        boolean opaqueHat = true;
        for (int y = 0; y < half && opaqueHat; y++) {
            for (int x = half; x < width; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 128) { opaqueHat = false; break; }
            }
        }
        for (int y = 0; y < half; y++) {
            for (int x = 0; x < width; x++) {
                if (opaqueHat && x >= half) continue;
                normalized.setRGB(x, y, skin.getRGB(x, y));
            }
        }
        return png(normalized);
    }

    private static BufferedImage readSkin(byte[] png) throws IOException {
        BufferedImage skin = ImageIO.read(new ByteArrayInputStream(checkedSkin(png)));
        if (skin == null) throw new IOException("Could not decode Minecraft skin PNG");
        int width = skin.getWidth();
        if (skin.getHeight() == width / 2) {
            // Vanilla treats the old hat region as unused when its legacy
            // transparency area is fully opaque (e.g. old skins filled with black).
            int half = width / 2;
            boolean opaque = true;
            for (int y = 0; y < half && opaque; y++) {
                for (int x = half; x < width; x++) {
                    if ((skin.getRGB(x, y) >>> 24) < 128) { opaque = false; break; }
                }
            }
            if (opaque) {
                BufferedImage alpha = new BufferedImage(width, half, BufferedImage.TYPE_INT_ARGB);
                alpha.setRGB(0, 0, half, half, skin.getRGB(0, 0, half, half, null, 0, half), 0, half);
                return alpha;
            }
        }
        return skin;
    }

    static byte[] stampPortrait(byte[] png, int size) throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(checkedPreview(png, size)));
        if (source == null) throw new IOException("Could not decode collected portrait PNG");
        if (size == HEAD_SIZE) return png;
        BufferedImage target = new BufferedImage(HEAD_SIZE, HEAD_SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < HEAD_SIZE; y++) {
            for (int x = 0; x < HEAD_SIZE; x++) target.setRGB(x, y, source.getRGB(x * size / HEAD_SIZE, y * size / HEAD_SIZE));
        }
        return png(target);
    }

    static byte[] checkedPreview(byte[] png, int size) throws IOException {
        if (png.length < 33 || png.length > MAX_PNG_BYTES || intAt(png, 0) != 0x89504e47
                || intAt(png, 4) != 0x0d0a1a0a || intAt(png, 8) != 13 || intAt(png, 12) != 0x49484452
                || intAt(png, 16) != size || intAt(png, 20) != size) {
            throw new IOException("Unexpected collected player preview PNG dimensions");
        }
        return png;
    }

    private static int intAt(byte[] bytes, int offset) {
        return (bytes[offset] & 255) << 24 | (bytes[offset + 1] & 255) << 16
                | (bytes[offset + 2] & 255) << 8 | (bytes[offset + 3] & 255);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var buffer = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", buffer)) throw new IOException("No PNG writer available");
        return buffer.toByteArray();
    }
}
