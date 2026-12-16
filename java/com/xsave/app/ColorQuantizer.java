package com.xsave.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Median-cut colour quantizer for GIF frames. Colours are collected in a
 * 15-bit RGB histogram, reduced to at most 256 palette entries, then mapped
 * through a 32K lookup table so per-pixel conversion stays fast on a phone.
 */
public final class ColorQuantizer {
    private static final int BINS = 1 << 15;

    private final byte[] palette;
    private final byte[] lut;

    private ColorQuantizer(byte[] palette, byte[] lut) {
        this.palette = palette;
        this.lut = lut;
    }

    public byte[] palette() {
        return palette;
    }

    /** Convert ARGB pixels into palette indices. */
    public byte[] quantize(int[] pixels) {
        byte[] indexed = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int bin = ((p >>> 19) & 0x1F) << 10
                    | ((p >>> 11) & 0x1F) << 5
                    | ((p >>> 3) & 0x1F);
            indexed[i] = lut[bin];
        }
        return indexed;
    }

    public static ColorQuantizer fromFrames(List<int[]> frames) {
        int[] histogram = new int[BINS];
        for (int[] frame : frames) {
            if (frame == null) continue;
            for (int p : frame) {
                int bin = ((p >>> 19) & 0x1F) << 10
                        | ((p >>> 11) & 0x1F) << 5
                        | ((p >>> 3) & 0x1F);
                histogram[bin]++;
            }
        }

        ArrayList<Bin> bins = new ArrayList<>();
        for (int i = 0; i < BINS; i++) {
            if (histogram[i] > 0) {
                bins.add(new Bin(i, histogram[i]));
            }
        }

        byte[] palette = new byte[768];
        int paletteCount = 0;

        if (bins.isEmpty()) {
            paletteCount = 1;
        } else if (bins.size() <= 256) {
            Collections.sort(bins, new Comparator<Bin>() {
                @Override
                public int compare(Bin a, Bin b) {
                    return Integer.compare(a.r + a.g + a.b, b.r + b.g + b.b);
                }
            });
            for (Bin bin : bins) {
                palette[paletteCount * 3] = (byte) bin.r;
                palette[paletteCount * 3 + 1] = (byte) bin.g;
                palette[paletteCount * 3 + 2] = (byte) bin.b;
                paletteCount++;
            }
        } else {
            PriorityQueue<Box> queue = new PriorityQueue<>(300, new Comparator<Box>() {
                @Override
                public int compare(Box a, Box b) {
                    int score = Long.compare(b.score, a.score);
                    return score != 0 ? score : Long.compare(b.total, a.total);
                }
            });
            queue.add(new Box(new ArrayList<>(bins)));

            while (queue.size() < 256) {
                Box box = queue.poll();
                if (box == null) break;
                Box[] parts = box.split();
                if (parts == null) {
                    queue.add(box);
                    break;
                }
                queue.add(parts[0]);
                queue.add(parts[1]);
            }

            int idx = 0;
            for (Box box : queue) {
                long sr = 0, sg = 0, sb = 0, total = 0;
                for (Bin bin : box.colors) {
                    sr += (long) bin.r * bin.count;
                    sg += (long) bin.g * bin.count;
                    sb += (long) bin.b * bin.count;
                    total += bin.count;
                }
                if (total <= 0) total = 1;
                palette[idx * 3] = (byte) (sr / total);
                palette[idx * 3 + 1] = (byte) (sg / total);
                palette[idx * 3 + 2] = (byte) (sb / total);
                idx++;
            }
            paletteCount = idx;
        }

        byte[] lut = new byte[BINS];
        for (int bin = 0; bin < BINS; bin++) {
            int r = expand(bin >>> 10);
            int g = expand((bin >>> 5) & 0x1F);
            int b = expand(bin & 0x1F);
            int best = 0;
            int bestDistance = Integer.MAX_VALUE;
            for (int i = 0; i < paletteCount; i++) {
                int pr = palette[i * 3] & 0xFF;
                int pg = palette[i * 3 + 1] & 0xFF;
                int pb = palette[i * 3 + 2] & 0xFF;
                int dr = r - pr;
                int dg = g - pg;
                int db = b - pb;
                int distance = dr * dr * 3 + dg * dg * 5 + db * db;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = i;
                }
            }
            lut[bin] = (byte) best;
        }

        return new ColorQuantizer(palette, lut);
    }

    private static int expand(int v5) {
        return (v5 << 3) | (v5 >>> 2);
    }

    private static final class Bin {
        final int r;
        final int g;
        final int b;
        final int count;

        Bin(int bin, int count) {
            int r5 = bin >>> 10;
            int g5 = (bin >>> 5) & 0x1F;
            int b5 = bin & 0x1F;
            this.r = (r5 << 3) | (r5 >>> 2);
            this.g = (g5 << 3) | (g5 >>> 2);
            this.b = (b5 << 3) | (b5 >>> 2);
            this.count = count;
        }
    }

    private static final class Box {
        final ArrayList<Bin> colors;
        final int rangeR;
        final int rangeG;
        final int rangeB;
        final int maxRange;
        final long total;
        final long score;

        Box(ArrayList<Bin> colors) {
            this.colors = colors;
            int minR = 255, minG = 255, minB = 255;
            int maxR = 0, maxG = 0, maxB = 0;
            long t = 0;
            if (colors != null) {
                for (Bin bin : colors) {
                    if (bin.r < minR) minR = bin.r;
                    if (bin.g < minG) minG = bin.g;
                    if (bin.b < minB) minB = bin.b;
                    if (bin.r > maxR) maxR = bin.r;
                    if (bin.g > maxG) maxG = bin.g;
                    if (bin.b > maxB) maxB = bin.b;
                    t += bin.count;
                }
            }
            rangeR = colors == null || colors.isEmpty() ? 0 : maxR - minR;
            rangeG = colors == null || colors.isEmpty() ? 0 : maxG - minG;
            rangeB = colors == null || colors.isEmpty() ? 0 : maxB - minB;
            maxRange = Math.max(rangeR, Math.max(rangeG, rangeB));
            total = t;
            score = maxRange * (t + 1L);
        }

        Box[] split() {
            if (colors.size() < 2 || maxRange == 0) return null;
            final int channel = (rangeR >= rangeG && rangeR >= rangeB) ? 0
                    : (rangeG >= rangeB ? 1 : 2);
            ArrayList<Bin> sorted = new ArrayList<>(colors);
            Collections.sort(sorted, new Comparator<Bin>() {
                @Override
                public int compare(Bin a, Bin b) {
                    if (channel == 0) return Integer.compare(a.r, b.r);
                    if (channel == 1) return Integer.compare(a.g, b.g);
                    return Integer.compare(a.b, b.b);
                }
            });

            long half = (total + 1) / 2;
            long cumulative = 0;
            int cut = 1;
            for (int i = 0; i < sorted.size() - 1; i++) {
                cumulative += sorted.get(i).count;
                cut = i + 1;
                if (cumulative >= half) break;
            }
            if (cut < 1) cut = 1;
            if (cut >= sorted.size()) cut = sorted.size() - 1;

            ArrayList<Bin> left = new ArrayList<>(sorted.subList(0, cut));
            ArrayList<Bin> right = new ArrayList<>(sorted.subList(cut, sorted.size()));
            return new Box[]{new Box(left), new Box(right)};
        }
    }
}
