package com.xsave.app;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Small, dependency-free animated GIF89a encoder (256-colour global palette,
 * full-frame LZW, infinite loop). Pure Java so it can be unit-tested on a host.
 */
public final class GifEncoder {
    private final OutputStream out;
    private final int width;
    private final int height;
    private boolean finished;

    public GifEncoder(OutputStream out, int width, int height, byte[] palette, int delayCs) throws IOException {
        if (palette == null || palette.length != 768) {
            throw new IllegalArgumentException("palette must contain 256 RGB entries");
        }
        if (width < 1 || height < 1 || width > 65535 || height > 65535) {
            throw new IllegalArgumentException("invalid GIF size");
        }
        this.out = out;
        this.width = width;
        this.height = height;

        out.write("GIF89a".getBytes(StandardCharsets.ISO_8859_1));
        writeShort(width);
        writeShort(height);
        out.write(0xF7); // global colour table, 8-bit colour resolution, 256 entries
        out.write(0);    // background colour index
        out.write(0);    // pixel aspect ratio
        out.write(palette);

        // Netscape looping extension: loop forever.
        out.write(0x21);
        out.write(0xFF);
        out.write(11);
        out.write("NETSCAPE2.0".getBytes(StandardCharsets.ISO_8859_1));
        out.write(3);
        out.write(1);
        writeShort(0);
        out.write(0);
    }

    public void writeFrame(byte[] indexedPixels, int delayCs) throws IOException {
        if (finished) throw new IllegalStateException("GIF already finished");
        if (indexedPixels == null || indexedPixels.length != width * height) {
            throw new IllegalArgumentException("frame pixel count does not match GIF size");
        }
        int delay = Math.max(1, Math.min(65535, delayCs));

        // Graphic control extension.
        out.write(0x21);
        out.write(0xF9);
        out.write(4);
        out.write(0x04); // disposal = 1 (leave in place), no transparency
        writeShort(delay);
        out.write(0);    // transparent colour index
        out.write(0);

        // Image descriptor (full canvas, global palette, not interlaced).
        out.write(0x2C);
        writeShort(0);
        writeShort(0);
        writeShort(width);
        writeShort(height);
        out.write(0);

        new LzwEncoder(out).encode(indexedPixels);
    }

    public void finish() throws IOException {
        if (finished) return;
        finished = true;
        out.write(0x3B);
        out.flush();
    }

    private void writeShort(int value) throws IOException {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
    }

    /** GIF-flavoured LZW with clear/end codes and 255-byte data sub-blocks. */
    private static final class LzwEncoder {
        private static final int CLEAR = 256;
        private static final int END = 257;
        private static final int TABLE_SIZE = 8192;

        private final OutputStream out;
        private final byte[] block = new byte[255];
        private int blockLen;
        private int bitBuf;
        private int bitCount;

        LzwEncoder(OutputStream out) {
            this.out = out;
        }

        void encode(byte[] pixels) throws IOException {
            out.write(8); // LZW minimum code size for a 256-colour palette

            int codeSize = 9;
            int nextCode = 258;
            int[] keys = new int[TABLE_SIZE];
            int[] codes = new int[TABLE_SIZE];
            Arrays.fill(keys, -1);

            writeCode(CLEAR, codeSize);
            if (pixels.length == 0) {
                writeCode(END, codeSize);
                flushBits();
                finishBlocks();
                return;
            }

            int prefix = pixels[0] & 0xFF;
            for (int i = 1; i < pixels.length; i++) {
                int k = pixels[i] & 0xFF;
                int key = (prefix << 8) | k;
                int slot = hash(key);
                int found = -1;
                while (keys[slot] != -1) {
                    if (keys[slot] == key) {
                        found = codes[slot];
                        break;
                    }
                    slot = (slot + 1) & (TABLE_SIZE - 1);
                }
                if (found != -1) {
                    prefix = found;
                    continue;
                }

                writeCode(prefix, codeSize);
                if (nextCode < 4096) {
                    if (nextCode >= (1 << codeSize) && codeSize < 12) {
                        codeSize++;
                    }
                    keys[slot] = key;
                    codes[slot] = nextCode++;
                } else {
                    writeCode(CLEAR, codeSize);
                    Arrays.fill(keys, -1);
                    nextCode = 258;
                    codeSize = 9;
                }
                prefix = k;
            }

            writeCode(prefix, codeSize);
            writeCode(END, codeSize);
            flushBits();
            finishBlocks();
        }

        private static int hash(int key) {
            key ^= key >>> 16;
            key *= 0x7feb352d;
            key ^= key >>> 15;
            return key & (TABLE_SIZE - 1);
        }

        private void writeCode(int code, int size) throws IOException {
            bitBuf |= (code & ((1 << size) - 1)) << bitCount;
            bitCount += size;
            while (bitCount >= 8) {
                writeByte(bitBuf & 0xFF);
                bitBuf >>>= 8;
                bitCount -= 8;
            }
        }

        private void writeByte(int value) throws IOException {
            block[blockLen++] = (byte) value;
            if (blockLen == 255) flushBlock();
        }

        private void flushBits() throws IOException {
            if (bitCount > 0) {
                writeByte(bitBuf & 0xFF);
                bitBuf = 0;
                bitCount = 0;
            }
        }

        private void flushBlock() throws IOException {
            if (blockLen > 0) {
                out.write(blockLen);
                out.write(block, 0, blockLen);
                blockLen = 0;
            }
        }

        private void finishBlocks() throws IOException {
            flushBlock();
            out.write(0); // block terminator
        }
    }
}
