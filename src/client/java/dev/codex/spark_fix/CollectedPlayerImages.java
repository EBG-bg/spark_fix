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
    private static final double CUBE_CENTER_X = HEAD_SIZE / 2.0;
    private static final double CUBE_CENTER_Y = HEAD_SIZE / 2.0;
    private static final double INNER_SCALE = 1.0;
    // Matches Minecraft's PlayerModel 2nd-layer hat expansion (9/8 = 1.125x the inner 8x8x8 head cube).
    private static final double HAT_SCALE = INNER_SCALE * 1.125;
    // Exact 1:1:1 orthographic cube basis (yaw = 30 deg, pitch = 20 deg, edge = 50px):
    // u = (L*cos30, L*sin30*sin20), w = (-L*sin30, L*cos30*sin20), v = (0, L*cos20).
    private static final double BASE_UX = 43.30127;
    private static final double BASE_UY = 8.55050;
    private static final double BASE_WX = -25.00000;
    private static final double BASE_WY = 14.80991;
    private static final double BASE_VX = 0.0;
    private static final double BASE_VY = 46.98463;

    private CollectedPlayerImages() { }

    static byte[] head(byte[] skinPng) throws IOException {
        BufferedImage skin = prepareEtfSkin(readSkin(skinPng));
        BufferedImage head = new BufferedImage(HEAD_SIZE, HEAD_SIZE, BufferedImage.TYPE_INT_ARGB);
        boolean baseTransparent = hasBaseHeadTransparency(skin);
        // Pass 1: Back faces of the extruded 2nd-layer hat shell behind the head (hair/hood/ears silhouette).
        paintCubeFace(head, skin, 48, 0, 0.58, HAT_SCALE, false, false, false, false, true);  // hat bottom
        paintCubeFace(head, skin, 56, 8, 0.62, HAT_SCALE, false, true, false, false, false);  // hat back
        paintCubeFace(head, skin, 32, 8, 0.66, HAT_SCALE, false, false, true, false, false);  // hat viewer-left

        // Pass 2: When an ETF/transparent skin leaves cutouts on the base head, render inner back faces first
        // so transparent eye/cheek/hair pixels show clean interior skin instead of solid black voids.
        if (baseTransparent) {
            paintCubeFace(head, skin, 16, 0, 0.58, INNER_SCALE, false, false, false, false, true);  // base bottom
            paintCubeFace(head, skin, 24, 8, 0.62, INNER_SCALE, false, true, false, false, false);  // base back
            paintCubeFace(head, skin, 0, 8, 0.66, INNER_SCALE, false, false, true, false, false);   // base viewer-left
        }

        // Pass 3: Front visible faces of the inner 8x8x8 base head cube.
        // Preserve pixel alpha rather than turning transparent pixels (0x00000000) into solid black (0xFF000000).
        paintCubeFace(head, skin, 8, 0, 1.09, INNER_SCALE, false, false, false, true, false);  // base top
        paintCubeFace(head, skin, 16, 8, 0.72, INNER_SCALE, false, false, false, false, false);// base viewer-right
        paintCubeFace(head, skin, 8, 8, 0.94, INNER_SCALE, false, true, false, false, false);  // base front

        // Pass 4: Front visible faces of the extruded 2nd-layer hat shell (alpha-blended over inner head).
        paintCubeFace(head, skin, 40, 0, 1.09, HAT_SCALE, false, false, false, true, false);  // hat top
        paintCubeFace(head, skin, 48, 8, 0.72, HAT_SCALE, false, false, false, false, false); // hat viewer-right
        paintCubeFace(head, skin, 40, 8, 0.94, HAT_SCALE, false, true, false, false, false);  // hat front
        return png(head);
    }

    /** Detects standard ETF player skin feature marker at (0..3, 16..19). */
    static boolean hasEtfMarker(BufferedImage skin) {
        if (skin == null || skin.getWidth() < 64 || skin.getHeight() < 64) return false;
        int scale = skin.getWidth() / 64;
        if (scale < 1 || skin.getHeight() < 64 * scale) return false;
        int p10 = skin.getRGB(scale, 16 * scale);
        int p01 = skin.getRGB(0, 17 * scale);
        int p20 = skin.getRGB(2 * scale, 16 * scale);
        int p31 = skin.getRGB(3 * scale, 17 * scale);
        int p02 = skin.getRGB(0, 18 * scale);
        int p13 = skin.getRGB(scale, 19 * scale);
        int p32 = skin.getRGB(3 * scale, 18 * scale);
        int p23 = skin.getRGB(2 * scale, 19 * scale);
        boolean greenOk = p20 == 0xFF00FF00 && p31 == 0xFF00FF00;
        boolean whiteOk = p32 == 0xFFFFFFFF && p23 == 0xFFFFFFFF;
        boolean redBlueRgb = p10 == 0xFFFF0000 && p01 == 0xFFFF0000 && p02 == 0xFF0000FF && p13 == 0xFF0000FF;
        boolean redBlueBgr = p10 == 0xFF0000FF && p01 == 0xFF0000FF && p02 == 0xFFFF0000 && p13 == 0xFFFF0000;
        return greenOk && whiteOk && (redBlueRgb || redBlueBgr);
    }

    private static BufferedImage prepareEtfSkin(BufferedImage skin) {
        if (!hasEtfMarker(skin)) return skin;
        int scale = skin.getWidth() / 64;
        // Check ETF villager nose choice at (53, 17); if a nose choice deletes overlay nose pixels, clear (43..44, 13..15).
        int noseChoice = etfChoiceNumber(skin.getRGB(53 * scale, 17 * scale));
        boolean removeNoseOverlay = noseChoice >= 1 && noseChoice <= 5;
        if (!removeNoseOverlay) return skin;
        BufferedImage copy = new BufferedImage(skin.getWidth(), skin.getHeight(), BufferedImage.TYPE_INT_ARGB);
        copy.setRGB(0, 0, skin.getWidth(), skin.getHeight(),
                skin.getRGB(0, 0, skin.getWidth(), skin.getHeight(), null, 0, skin.getWidth()), 0, skin.getWidth());
        for (int y = 13 * scale; y < 16 * scale; y++) {
            for (int x = 43 * scale; x < 45 * scale; x++) {
                copy.setRGB(x, y, 0);
            }
        }
        return copy;
    }

    private static int etfChoiceNumber(int argb) {
        return switch (argb) {
            case 0xFFFF00FF -> 1; // pink/magenta
            case 0xFF00FFFF -> 2; // cyan
            case 0xFFFF0000, 0xFF0000FF -> 3; // red / blue
            case 0xFF00FF00 -> 4; // green
            case 0xFF906030, 0xFF306090 -> 5; // brown
            default -> 0;
        };
    }

    private static boolean hasBaseHeadTransparency(BufferedImage skin) {
        int scale = Math.max(1, skin.getWidth() / 64);
        for (int y = 0; y < 8 * scale; y++) {
            for (int x = 8 * scale; x < 16 * scale; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 255) return true;
            }
        }
        for (int y = 8 * scale; y < 16 * scale; y++) {
            for (int x = 8 * scale; x < 24 * scale; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 255) return true;
            }
        }
        return false;
    }

    private static void paintCubeFace(BufferedImage target, BufferedImage skin, int texX, int texY, double light,
                                      double cubeScale, boolean opaque, boolean frontOrBack, boolean viewerLeft,
                                      boolean top, boolean bottom) {
        double ux = BASE_UX * cubeScale, uy = BASE_UY * cubeScale;
        double wx = BASE_WX * cubeScale, wy = BASE_WY * cubeScale;
        double vx = BASE_VX * cubeScale, vy = BASE_VY * cubeScale;
        // Back-top-left corner of the centered cube.
        double originX = CUBE_CENTER_X - 0.5 * (ux + wx + vx);
        double originY = CUBE_CENTER_Y - 0.5 * (uy + wy + vy);

        double x0, y0, ax, ay, bx, by;
        if (top) {
            x0 = originX; y0 = originY;
            ax = ux; ay = uy;
            bx = wx; by = wy;
        } else if (bottom) {
            x0 = originX + vx; y0 = originY + vy;
            ax = ux; ay = uy;
            bx = wx; by = wy;
        } else if (frontOrBack) {
            if (texX == 56 || texX == 24) {
                // Back face (u runs right->left when viewed from behind, matching Minecraft skin UV layout).
                x0 = originX + ux; y0 = originY + uy;
                ax = -ux; ay = -uy;
                bx = vx; by = vy;
            } else {
                // Front face.
                x0 = originX + wx; y0 = originY + wy;
                ax = ux; ay = uy;
                bx = vx; by = vy;
            }
        } else if (viewerLeft) {
            // Viewer-left side (player's right side of head): u runs back->front along +w.
            x0 = originX; y0 = originY;
            ax = wx; ay = wy;
            bx = vx; by = vy;
        } else {
            // Viewer-right side (player's left side of head): u runs front->back along -w.
            x0 = originX + ux + wx; y0 = originY + uy + wy;
            ax = -wx; ay = -wy;
            bx = vx; by = vy;
        }
        paintLayer(target, skin, texX, texY, light, opaque, x0, y0, ax, ay, bx, by);
    }

    private static void paintLayer(BufferedImage target, BufferedImage skin, int texX, int texY, double light,
                                   boolean opaque, double x0, double y0, double ux, double uy, double vx, double vy) {
        int scale = skin.getWidth() / 64;
        int faceSize = 8 * scale;
        double determinant = ux * vy - uy * vx;
        if (Math.abs(determinant) < 1e-6) return;
        for (int y = 0; y < HEAD_SIZE; y++) {
            for (int x = 0; x < HEAD_SIZE; x++) {
                double dx = x + 0.5 - x0, dy = y + 0.5 - y0;
                double u = (dx * vy - dy * vx) / determinant;
                double v = (ux * dy - uy * dx) / determinant;
                if (u < 0 || u > 1 || v < 0 || v > 1) continue;
                int ix = Math.min(faceSize - 1, (int) (faceSize * u));
                int iy = Math.min(faceSize - 1, (int) (faceSize * v));
                int sample = skin.getRGB(texX * scale + ix, texY * scale + iy);
                int alpha = opaque ? 255 : (sample >>> 24);
                if (alpha == 0) continue;
                int r = Math.min(255, (int) ((sample >> 16 & 255) * light));
                int g = Math.min(255, (int) ((sample >> 8 & 255) * light));
                int b = Math.min(255, (int) ((sample & 255) * light));
                int shaded = alpha << 24 | r << 16 | g << 8 | b;
                if (alpha == 255) {
                    target.setRGB(x, y, shaded);
                } else {
                    target.setRGB(x, y, blendArgb(target.getRGB(x, y), shaded));
                }
            }
        }
    }

    static byte[] tabFace(int[] skin, int width, boolean showHat) throws IOException {
        // TAB readbacks are cropped to 48x16; full skins keep their native HD resolution.
        int scale = width >= 64 ? width / 64 : 1;
        if (width < 48 || width >= 64 && width % 64 != 0
                || skin == null || skin.length < (long) width * 16 * scale) {
            throw new IOException("Invalid skin pixels for a TAB face");
        }
        BufferedImage face = new BufferedImage(FACE_SIZE, FACE_SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < FACE_SIZE; y++) {
            for (int x = 0; x < FACE_SIZE; x++) {
                int row = ((8 + y) * scale + scale / 2) * width;
                int pixel = skin[row + (8 + x) * scale + scale / 2];
                if (showHat) pixel = overlay(pixel, skin[row + (40 + x) * scale + scale / 2]);
                face.setRGB(x, y, pixel);
            }
        }
        return png(face);
    }

    private static int blendArgb(int dst, int src) {
        int sa = src >>> 24;
        if (sa == 0) return dst;
        if (sa == 255) return src;
        int da = dst >>> 24;
        if (da == 0) return src;
        int outA = sa + da * (255 - sa) / 255;
        if (outA == 0) return 0;
        int sr = src >> 16 & 255, sg = src >> 8 & 255, sb = src & 255;
        int dr = dst >> 16 & 255, dg = dst >> 8 & 255, db = dst & 255;
        int r = (sr * sa + dr * da * (255 - sa) / 255) / outA;
        int g = (sg * sa + dg * da * (255 - sa) / 255) / outA;
        int b = (sb * sa + db * da * (255 - sa) / 255) / outA;
        return outA << 24 | Math.min(255, r) << 16 | Math.min(255, g) << 8 | Math.min(255, b);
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
        int quarter = width / 4;
        boolean opaqueHat = true;
        for (int y = 0; y < quarter && opaqueHat; y++) {
            for (int x = half; x < width; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 128) { opaqueHat = false; break; }
            }
        }
        for (int y = 0; y < half; y++) {
            for (int x = 0; x < width; x++) {
                if (opaqueHat && x >= half && y < quarter) continue;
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
            // Vanilla treats the legacy hat rectangle (x: W/2..W, y: 0..W/4) as unused
            // when fully opaque (e.g. old skins filled with solid black).
            int half = width / 2;
            int quarter = width / 4;
            boolean opaque = true;
            for (int y = 0; y < quarter && opaque; y++) {
                for (int x = half; x < width; x++) {
                    if ((skin.getRGB(x, y) >>> 24) < 128) { opaque = false; break; }
                }
            }
            if (opaque) {
                BufferedImage alpha = new BufferedImage(width, half, BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < half; y++) {
                    for (int x = 0; x < width; x++) {
                        if (x >= half && y < quarter) continue;
                        alpha.setRGB(x, y, skin.getRGB(x, y));
                    }
                }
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
