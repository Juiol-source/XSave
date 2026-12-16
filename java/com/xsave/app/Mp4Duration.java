package com.xsave.app;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Minimal pure-Java MP4 duration reader. Some ROM media stacks refuse to
 * report a duration for X's audio-less tweet_video MP4s, so reading the
 * mvhd/mdhd box directly makes GIF conversion independent of that.
 */
final class Mp4Duration {
    private Mp4Duration() {}

    static long readMs(String path) {
        try (RandomAccessFile raf = new RandomAccessFile(path, "r")) {
            long ms = scanForDuration(raf, 0, raf.length(), 0);
            if (ms > 0) return ms;
            // Fallback: search the moov box for an mdhd duration.
            long length = raf.length();
            long pos = 0;
            while (pos + 8 <= length) {
                raf.seek(pos);
                long size = readU32(raf);
                String type = readType(raf);
                long header = 8;
                if (size == 1) {
                    if (pos + 16 > length) break;
                    size = raf.readLong();
                    header = 16;
                } else if (size == 0) {
                    size = length - pos;
                }
                if (size < header || size > length - pos) break;
                if ("moov".equals(type)) {
                    double mdhdSec = findTimeBox(raf, pos + header, pos + size, "mdhd");
                    if (mdhdSec > 0) return Math.round(mdhdSec * 1000.0);
                }
                pos += size;
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private static long scanForDuration(RandomAccessFile raf, long start, long end, int depth)
            throws IOException {
        if (depth > 8) return 0;
        long pos = start;
        while (pos + 8 <= end) {
            raf.seek(pos);
            long size = readU32(raf);
            String type = readType(raf);
            long header = 8;
            if (size == 1) {
                if (pos + 16 > end) break;
                size = raf.readLong();
                header = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < header || size > end - pos) break;

            long contentStart = pos + header;
            long contentEnd = pos + size;
            if ("mvhd".equals(type)) {
                double seconds = readTimeBox(raf, contentStart, contentEnd);
                if (seconds > 0) return Math.round(seconds * 1000.0);
            } else if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)) {
                long seconds = scanForDurationBoxes(raf, contentStart, contentEnd, depth + 1);
                if (seconds > 0) return seconds;
            }
            pos += size;
        }
        return 0;
    }

    /**
     * Like scanForDuration but returns milliseconds and only descends into
     * containers. Kept separate so the top-level search can return the first
     * usable time box while the fallback specifically prefers mdhd.
     */
    private static long scanForDurationBoxes(RandomAccessFile raf, long start, long end, int depth)
            throws IOException {
        if (depth > 8) return 0;
        long pos = start;
        while (pos + 8 <= end) {
            raf.seek(pos);
            long size = readU32(raf);
            String type = readType(raf);
            long header = 8;
            if (size == 1) {
                if (pos + 16 > end) break;
                size = raf.readLong();
                header = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < header || size > end - pos) break;
            long contentStart = pos + header;
            long contentEnd = pos + size;
            if ("mvhd".equals(type) || "mdhd".equals(type)) {
                double seconds = readTimeBox(raf, contentStart, contentEnd);
                if (seconds > 0) return Math.round(seconds * 1000.0);
            } else if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)
                    || "minf".equals(type)) {
                long ms = scanForDurationBoxes(raf, contentStart, contentEnd, depth + 1);
                if (ms > 0) return ms;
            }
            pos += size;
        }
        return 0;
    }

    private static double findTimeBox(RandomAccessFile raf, long start, long end, String wanted)
            throws IOException {
        long pos = start;
        while (pos + 8 <= end) {
            raf.seek(pos);
            long size = readU32(raf);
            String type = readType(raf);
            long header = 8;
            if (size == 1) {
                if (pos + 16 > end) break;
                size = raf.readLong();
                header = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < header || size > end - pos) break;
            long contentStart = pos + header;
            long contentEnd = pos + size;
            if (wanted.equals(type)) {
                double seconds = readTimeBox(raf, contentStart, contentEnd);
                if (seconds > 0) return seconds;
            } else if ("moov".equals(type) || "trak".equals(type) || "mdia".equals(type)) {
                double seconds = findTimeBox(raf, contentStart, contentEnd, wanted);
                if (seconds > 0) return seconds;
            }
            pos += size;
        }
        return 0;
    }

    private static double readTimeBox(RandomAccessFile raf, long start, long end)
            throws IOException {
        if (end - start < 20) return 0;
        raf.seek(start);
        int version = raf.readUnsignedByte();
        raf.skipBytes(3);
        long timescale;
        long duration;
        if (version == 1) {
            if (end - start < 32) return 0;
            raf.skipBytes(16); // creation + modification (64-bit each)
            timescale = readU32(raf);
            duration = raf.readLong();
        } else {
            raf.skipBytes(8); // creation + modification (32-bit each)
            timescale = readU32(raf);
            duration = readU32(raf);
        }
        if (timescale <= 0 || duration <= 0 || duration == 0xFFFFFFFFL) return 0;
        return (double) duration / (double) timescale;
    }

    private static long readU32(RandomAccessFile raf) throws IOException {
        return ((long) raf.readUnsignedByte() << 24)
                | ((long) raf.readUnsignedByte() << 16)
                | ((long) raf.readUnsignedByte() << 8)
                | (long) raf.readUnsignedByte();
    }

    private static String readType(RandomAccessFile raf) throws IOException {
        byte[] b = new byte[4];
        raf.readFully(b);
        return new String(b, "ISO-8859-1");
    }
}
