package com.xsave.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Converts a silent MP4 (a regular video clip or the MP4 behind an X "GIF")
 * into a real animated GIF. It first uses MediaMetadataRetriever frames and
 * falls back to a sequential MediaCodec decoder for ROMs that cannot extract
 * frames from X's audio-less tweet_video files.
 */
public final class VideoToGifConverter {
    public static final long MAX_DURATION_MS = 30_000L;
    private static final int MAX_DIMENSION_SHORT = 480;
    private static final int MAX_DIMENSION_LONG = 360;
    private static final long[] PROBE_TIMES_US = {
            0L, 33_000L, 100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L
    };
    private static final int[] PROBE_OPTIONS = {
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            MediaMetadataRetriever.OPTION_CLOSEST,
            MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
            MediaMetadataRetriever.OPTION_NEXT_SYNC
    };

    public interface ProgressListener {
        void onProgress(int percent);
    }

    private VideoToGifConverter() {}

    public static void convert(Context context, String inputPath, File outputFile,
                               ProgressListener listener) throws IOException {
        convertInternal(context, inputPath, outputFile, listener, true);
    }

    private static void convertInternal(Context context, String inputPath, File outputFile,
                                        ProgressListener listener, boolean allowRemux)
            throws IOException {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        FileInputStream retrieverFd = null;
        try {
            retriever.setDataSource(inputPath);
            long mp4Ms = Mp4Duration.readMs(inputPath);
            long extractorMs = durationFromExtractor(inputPath);
            long retrieverMs = 0;
            String retrieverMeta = null;
            try {
                retrieverMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                retrieverMs = Long.parseLong(retrieverMeta);
            } catch (Exception ignored) {
            }
            long durationMs = mp4Ms > 0 ? mp4Ms : (extractorMs > 0 ? extractorMs : retrieverMs);
            if (durationMs <= 0) {
                CrashLog.writeText(context, "xsave-gif-duration",
                        "size=" + new File(inputPath).length()
                                + "\nmp4=" + mp4Ms + "\nextractor=" + extractorMs
                                + "\nretrieverMeta=" + retrieverMeta + "\n");
                throw new IOException("读不到视频时长，无法转换成 GIF");
            }
            if (durationMs > MAX_DURATION_MS + 80) {
                throw new IOException("GIF 转码最长支持 30 秒，请改为保存 MP4");
            }

            final boolean shortClip = durationMs <= 10_000L;
            final int delayCs = shortClip ? 8 : 10; // 12.5 fps or 10 fps
            final int maxDim = shortClip ? MAX_DIMENSION_SHORT : MAX_DIMENSION_LONG;
            int frameCount = (int) Math.max(1, Math.round(durationMs / (delayCs * 10.0)));
            if (frameCount > 400) frameCount = 400;

            Bitmap probe = probeAnyFrame(retriever);
            if (probe == null) {
                // Some ROMs only expose the media through a file descriptor.
                FileInputStream candidateStream = null;
                MediaMetadataRetriever candidate = null;
                try {
                    candidateStream = new FileInputStream(inputPath);
                    candidate = new MediaMetadataRetriever();
                    candidate.setDataSource(candidateStream.getFD());
                    Bitmap candidateProbe = probeAnyFrame(candidate);
                    if (candidateProbe != null) {
                        probe = candidateProbe;
                        try {
                            retriever.release();
                        } catch (Exception ignored) {
                        }
                        retriever = candidate;
                        candidate = null;
                        retrieverFd = candidateStream;
                        candidateStream = null;
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (candidate != null) {
                        try {
                            candidate.release();
                        } catch (Exception ignored) {
                        }
                    }
                    if (candidateStream != null) {
                        try {
                            candidateStream.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            if (probe == null) {
                if (allowRemux && remuxAndConvert(context, inputPath, outputFile, listener)) {
                    return;
                }
                int rotationHint = rotationFromRetriever(retriever);
                try {
                    convertWithCodec(context, inputPath, outputFile, durationMs,
                            rotationHint, listener);
                } catch (Throwable error) {
                    CrashLog.writeText(context, "xsave-gif-codec",
                            "size=" + new File(inputPath).length() + "\n"
                                    + CrashLog.stackTrace(error));
                    if (error instanceof IOException) throw (IOException) error;
                    throw new IOException("视频解码失败，请尝试保存 MP4", error);
                }
                return;
            }
            int srcW = probe.getWidth();
            int srcH = probe.getHeight();
            probe.recycle();
            if (srcW < 1 || srcH < 1) {
                throw new IOException("视频尺寸异常，无法转换成 GIF");
            }

            double scale = Math.min(1.0, maxDim / (double) Math.max(srcW, srcH));
            int outW = Math.max(2, even((int) Math.round(srcW * scale)));
            int outH = Math.max(2, even((int) Math.round(srcH * scale)));
            if (outW > 640 || outH > 640) {
                throw new IOException("视频尺寸过大，无法转换成 GIF");
            }

            // First pass: gather a handful of frames for a single global palette.
            List<int[]> samples = new ArrayList<>();
            int sampleCount = Math.min(8, frameCount);
            for (int i = 0; i < sampleCount; i++) {
                long tMs = (long) ((i + 0.5) * durationMs / sampleCount);
                Bitmap bm = frameAt(retriever, tMs * 1000L, outW, outH);
                if (bm == null) continue;
                int[] pixels = new int[outW * outH];
                bm.getPixels(pixels, 0, outW, 0, 0, outW, outH);
                bm.recycle();
                samples.add(pixels);
            }
            if (samples.isEmpty()) {
                if (allowRemux && remuxAndConvert(context, inputPath, outputFile, listener)) {
                    return;
                }
                int rotationHint = rotationFromRetriever(retriever);
                try {
                    convertWithCodec(context, inputPath, outputFile, durationMs,
                            rotationHint, listener);
                } catch (Throwable error) {
                    CrashLog.writeText(context, "xsave-gif-codec",
                            "size=" + new File(inputPath).length() + "\n"
                                    + CrashLog.stackTrace(error));
                    if (error instanceof IOException) throw (IOException) error;
                    throw new IOException("视频解码失败，请尝试保存 MP4", error);
                }
                return;
            }
            ColorQuantizer quantizer = ColorQuantizer.fromFrames(samples);
            samples.clear();
            if (listener != null) listener.onProgress(0);

            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outputFile), 128 * 1024)) {
                GifEncoder encoder = new GifEncoder(out, outW, outH, quantizer.palette(), delayCs);
                byte[] lastIndexed = null;
                int[] pixels = new int[outW * outH];
                for (int i = 0; i < frameCount; i++) {
                    long timeUs = (long) (i * (durationMs * 1000.0) / frameCount);
                    Bitmap bm = frameAt(retriever, timeUs, outW, outH);
                    byte[] indexed;
                    if (bm != null) {
                        bm.getPixels(pixels, 0, outW, 0, 0, outW, outH);
                        bm.recycle();
                        indexed = quantizer.quantize(pixels);
                        lastIndexed = indexed;
                    } else if (lastIndexed != null) {
                        indexed = lastIndexed;
                    } else {
                        indexed = new byte[outW * outH];
                    }
                    encoder.writeFrame(indexed, delayCs);
                    if (listener != null) {
                        listener.onProgress((int) Math.round((i + 1) * 100.0 / frameCount));
                    }
                }
                encoder.finish();
            }
            if (outputFile.length() < 32) {
                throw new IOException("GIF 生成失败");
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("视频格式不受支持，无法转换成 GIF", e);
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
            if (retrieverFd != null) {
                try {
                    retrieverFd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static boolean remuxAndConvert(Context context, String inputPath, File outputFile,
                                           ProgressListener listener) {
        File remuxed = new File(outputFile.getParentFile(), outputFile.getName() + ".remux.mp4");
        try {
            Mp4Remuxer.remux(new File(inputPath), remuxed);
            if (remuxed.length() < 1024) throw new IOException("重新封装后的文件无效");
            convertInternal(context, remuxed.getAbsolutePath(), outputFile, listener, false);
            return true;
        } catch (Throwable error) {
            CrashLog.writeText(context, "xsave-gif-remux", CrashLog.stackTrace(error));
            return false;
        } finally {
            try {
                remuxed.delete();
            } catch (Exception ignored) {
            }
        }
    }

    private static Bitmap probeAnyFrame(MediaMetadataRetriever retriever) {
        for (int option : PROBE_OPTIONS) {
            for (long timeUs : PROBE_TIMES_US) {
                try {
                    Bitmap bm = retriever.getFrameAtTime(timeUs, option);
                    if (bm != null) return bm;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static int rotationFromRetriever(MediaMetadataRetriever retriever) {
        try {
            String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            return normalizeRotation(Integer.parseInt(value));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static int normalizeRotation(int rotation) {
        int r = ((rotation % 360) + 360) % 360;
        return (r == 90 || r == 180 || r == 270) ? r : 0;
    }

    // ------------------------------------------------ MediaCodec fallback

    private interface FrameConsumer {
        void onFrame(Image image, long ptsUs) throws IOException;
    }

    private static void convertWithCodec(Context context, String inputPath, File outputFile,
                                         long durationMs, int rotationHint,
                                         ProgressListener listener) throws IOException {
        String mime = null;
        int srcW = 0;
        int srcH = 0;
        int rotation = normalizeRotation(rotationHint);
        StringBuilder diag = new StringBuilder();
        diag.append("path=").append(inputPath).append("\nsize=")
                .append(new File(inputPath).length()).append('\n');
        ExtractorHolder probe = openVideoExtractor(inputPath, diag);
        if (probe != null) {
            try {
                mime = probe.mime;
                srcW = probe.format.getInteger(MediaFormat.KEY_WIDTH);
                srcH = probe.format.getInteger(MediaFormat.KEY_HEIGHT);
                try {
                    if (probe.format.containsKey(MediaFormat.KEY_ROTATION)) {
                        int r = normalizeRotation(probe.format.getInteger(MediaFormat.KEY_ROTATION));
                        if (r != 0) rotation = r;
                    }
                } catch (Exception ignored) {
                }
            } finally {
                probe.close();
            }
        }
        if (mime == null || srcW <= 0 || srcH <= 0) {
            CrashLog.writeText(context, "xsave-gif-probe", diag.toString());
            throw new IOException("无法读取视频画面信息，请尝试保存 MP4");
        }

        final boolean shortClip = durationMs <= 10_000L;
        final int delayCs = shortClip ? 8 : 10;
        final int maxDim = shortClip ? MAX_DIMENSION_SHORT : MAX_DIMENSION_LONG;
        int frameCount = (int) Math.max(1, Math.round(durationMs / (delayCs * 10.0)));
        if (frameCount > 400) frameCount = 400;

        boolean swapped = rotation == 90 || rotation == 270;
        int displayW = swapped ? srcH : srcW;
        int displayH = swapped ? srcW : srcH;
        double scale = Math.min(1.0, maxDim / (double) Math.max(displayW, displayH));
        int outW = Math.max(2, even((int) Math.round(displayW * scale)));
        int outH = Math.max(2, even((int) Math.round(displayH * scale)));
        if (outW > 640 || outH > 640) {
            throw new IOException("视频尺寸过大，无法转换成 GIF");
        }

        final int fOutW = outW;
        final int fOutH = outH;
        final int fRotation = rotation;
        final int fFrameCount = frameCount;

        final long[] sampleTargets = new long[Math.min(8, frameCount)];
        for (int i = 0; i < sampleTargets.length; i++) {
            sampleTargets[i] = (long) ((i + 0.5) * durationMs * 1000.0 / sampleTargets.length);
        }
        final List<int[]> samples = new ArrayList<>();
        final int[] nextSample = {0};
        decodeWithCodec(inputPath, new FrameConsumer() {
            @Override
            public void onFrame(Image image, long ptsUs) throws IOException {
                if (image == null || nextSample[0] >= sampleTargets.length) return;
                if (ptsUs < sampleTargets[nextSample[0]]) return;
                int[] pixels = imageToPixels(image, fOutW, fOutH, fRotation);
                while (nextSample[0] < sampleTargets.length
                        && sampleTargets[nextSample[0]] <= ptsUs) {
                    samples.add(pixels);
                    nextSample[0]++;
                }
            }
        });
        if (samples.isEmpty()) {
            throw new IOException("视频解码没有输出画面，请尝试保存 MP4");
        }
        ColorQuantizer quantizer = ColorQuantizer.fromFrames(samples);
        samples.clear();
        if (listener != null) listener.onProgress(5);

        final long[] targets = new long[frameCount];
        for (int i = 0; i < frameCount; i++) {
            targets[i] = (long) (i * (durationMs * 1000.0) / frameCount);
        }
        final byte[][] lastIndexed = {null};

        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outputFile), 128 * 1024)) {
            final GifEncoder encoder = new GifEncoder(out, outW, outH, quantizer.palette(), delayCs);
            final int[] nextTarget = {0};
            decodeWithCodec(inputPath, new FrameConsumer() {
                @Override
                public void onFrame(Image image, long ptsUs) throws IOException {
                    if (image == null || nextTarget[0] >= fFrameCount) return;
                    if (ptsUs < targets[nextTarget[0]]) return;
                    int[] pixels = imageToPixels(image, fOutW, fOutH, fRotation);
                    byte[] indexed = quantizer.quantize(pixels);
                    lastIndexed[0] = indexed;
                    while (nextTarget[0] < fFrameCount && targets[nextTarget[0]] <= ptsUs) {
                        encoder.writeFrame(indexed, delayCs);
                        nextTarget[0]++;
                        if (listener != null) {
                            listener.onProgress(5 + (int) Math.round(nextTarget[0] * 95.0 / fFrameCount));
                        }
                    }
                }
            });
            if (lastIndexed[0] == null) {
                throw new IOException("视频解码没有输出画面，请尝试保存 MP4");
            }
            while (nextTarget[0] < fFrameCount) {
                encoder.writeFrame(lastIndexed[0], delayCs);
                nextTarget[0]++;
                if (listener != null) {
                    listener.onProgress(5 + (int) Math.round(nextTarget[0] * 95.0 / fFrameCount));
                }
            }
            encoder.finish();
        }
        if (outputFile.length() < 32) {
            throw new IOException("GIF 生成失败");
        }
    }

    private static final class ExtractorHolder {
        final MediaExtractor extractor;
        final FileInputStream fdStream;
        final int trackIndex;
        final MediaFormat format;
        final String mime;

        ExtractorHolder(MediaExtractor extractor, FileInputStream fdStream, int trackIndex,
                        MediaFormat format, String mime) {
            this.extractor = extractor;
            this.fdStream = fdStream;
            this.trackIndex = trackIndex;
            this.format = format;
            this.mime = mime;
        }

        void close() {
            try {
                extractor.release();
            } catch (Exception ignored) {
            }
            if (fdStream != null) {
                try {
                    fdStream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * Opens a MediaExtractor and locates the video track. Some ROM builds
     * refuse to expose tracks for X's audio-less tweet_video MP4s by path, so
     * a file-descriptor data source is attempted as a fallback.
     */
    private static ExtractorHolder openVideoExtractor(String path, StringBuilder diag) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(path);
            int count = ex.getTrackCount();
            if (diag != null) diag.append("pathTracks=").append(count).append('\n');
            for (int i = 0; i < count; i++) {
                MediaFormat format = ex.getTrackFormat(i);
                if (diag != null) diag.append("  path[").append(i).append("] ")
                        .append(format).append('\n');
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    return new ExtractorHolder(ex, null, i, format, mime);
                }
            }
        } catch (Throwable t) {
            if (diag != null) diag.append("pathError=").append(t).append('\n');
        }
        try {
            ex.release();
        } catch (Exception ignored) {
        }

        FileInputStream fis = null;
        MediaExtractor fdEx = null;
        try {
            fis = new FileInputStream(path);
            fdEx = new MediaExtractor();
            fdEx.setDataSource(fis.getFD());
            int count = fdEx.getTrackCount();
            if (diag != null) diag.append("fdTracks=").append(count).append('\n');
            for (int i = 0; i < count; i++) {
                MediaFormat format = fdEx.getTrackFormat(i);
                if (diag != null) diag.append("  fd[").append(i).append("] ")
                        .append(format).append('\n');
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    return new ExtractorHolder(fdEx, fis, i, format, mime);
                }
            }
        } catch (Throwable t) {
            if (diag != null) diag.append("fdError=").append(t).append('\n');
        }
        if (fdEx != null) {
            try {
                fdEx.release();
            } catch (Exception ignored) {
            }
        }
        if (fis != null) {
            try {
                fis.close();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static void decodeWithCodec(String inputPath, FrameConsumer consumer) throws IOException {
        ExtractorHolder holder = null;
        MediaCodec codec = null;
        try {
            StringBuilder diag = new StringBuilder();
            holder = openVideoExtractor(inputPath, diag);
            if (holder == null) throw new IOException("找不到视频轨道");
            MediaExtractor extractor = holder.extractor;
            MediaFormat format = holder.format;
            String mime = holder.mime;
            extractor.selectTrack(holder.trackIndex);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            boolean inputDone = false;
            boolean outputDone = false;
            long startedAt = System.currentTimeMillis();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!outputDone) {
                if (System.currentTimeMillis() - startedAt > 120_000L) {
                    throw new IOException("视频解码超时，请尝试保存 MP4");
                }
                if (!inputDone) {
                    int inputIndex = codec.dequeueInputBuffer(10_000);
                    if (inputIndex >= 0) {
                        ByteBuffer input = codec.getInputBuffer(inputIndex);
                        if (input == null) throw new IOException("视频解码器输入缓冲区不可用");
                        input.clear();
                        int sampleSize = extractor.readSampleData(input, 0);
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long pts = extractor.getSampleTime();
                            if (pts < 0) pts = 0;
                            codec.queueInputBuffer(inputIndex, 0, sampleSize, pts, 0);
                            extractor.advance();
                        }
                    }
                }
                int outputIndex = codec.dequeueOutputBuffer(info, 10_000);
                if (outputIndex >= 0) {
                    boolean endOfStream = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0) {
                        Image image = null;
                        try {
                            image = codec.getOutputImage(outputIndex);
                        } catch (Exception ignored) {
                        }
                        try {
                            consumer.onFrame(image, Math.max(0, info.presentationTimeUs));
                        } finally {
                            if (image != null) {
                                try {
                                    image.close();
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outputIndex, false);
                    if (endOfStream) outputDone = true;
                }
            }
        } catch (MediaCodec.CodecException e) {
            throw new IOException("视频解码失败，请尝试保存 MP4", e);
        } catch (IllegalArgumentException e) {
            throw new IOException("这个视频的编码格式暂时无法转成 GIF，请保存 MP4", e);
        } catch (IllegalStateException e) {
            throw new IOException("视频解码器异常，请尝试保存 MP4", e);
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Exception ignored) {
                }
                try {
                    codec.release();
                } catch (Exception ignored) {
                }
            }
            if (holder != null) holder.close();
        }
    }

    /** Converts a YUV_420_888 decoder frame directly to an RGB bitmap buffer. */
    private static int[] imageToPixels(Image image, int outW, int outH, int rotation)
            throws IOException {
        Image.Plane[] planes = image.getPlanes();
        if (planes.length < 3) {
            throw new IOException("视频解码器输出了不支持的画面格式");
        }
        Rect crop = image.getCropRect();
        int cropW = crop.width();
        int cropH = crop.height();
        if (cropW <= 0 || cropH <= 0) {
            throw new IOException("视频画面尺寸异常");
        }
        ByteBuffer yBuffer = planes[0].getBuffer();
        ByteBuffer uBuffer = planes[1].getBuffer();
        ByteBuffer vBuffer = planes[2].getBuffer();
        int yRowStride = planes[0].getRowStride();
        int yPixelStride = planes[0].getPixelStride();
        int uRowStride = planes[1].getRowStride();
        int uPixelStride = planes[1].getPixelStride();
        int vRowStride = planes[2].getRowStride();
        int vPixelStride = planes[2].getPixelStride();

        int[] pixels = new int[outW * outH];
        for (int y = 0; y < outH; y++) {
            double dy = (y + 0.5) / outH;
            for (int x = 0; x < outW; x++) {
                double dx = (x + 0.5) / outW;
                double uCoord;
                double vCoord;
                switch (rotation) {
                    case 90:
                        uCoord = dy;
                        vCoord = 1.0 - dx;
                        break;
                    case 180:
                        uCoord = 1.0 - dx;
                        vCoord = 1.0 - dy;
                        break;
                    case 270:
                        uCoord = 1.0 - dy;
                        vCoord = dx;
                        break;
                    default:
                        uCoord = dx;
                        vCoord = dy;
                        break;
                }
                int sx = Math.min(cropW - 1, (int) (uCoord * cropW));
                int sy = Math.min(cropH - 1, (int) (vCoord * cropH));
                int px = crop.left + sx;
                int py = crop.top + sy;
                int yValue = yBuffer.get(py * yRowStride + px * yPixelStride) & 0xFF;
                int cx = px >> 1;
                int cy = py >> 1;
                int uValue = uBuffer.get(cy * uRowStride + cx * uPixelStride) & 0xFF;
                int vValue = vBuffer.get(cy * vRowStride + cx * vPixelStride) & 0xFF;

                int c = Math.max(0, yValue - 16);
                int d = uValue - 128;
                int e = vValue - 128;
                int r = clamp((298 * c + 409 * e + 128) >> 8);
                int g = clamp((298 * c - 100 * d - 208 * e + 128) >> 8);
                int b = clamp((298 * c + 516 * d + 128) >> 8);
                pixels[y * outW + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return pixels;
    }

    private static int clamp(int value) {
        if (value < 0) return 0;
        if (value > 255) return 255;
        return value;
    }

    // --------------------------------------------------- Retriever fallback

    private static long durationFromExtractor(String path) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(path);
            int videoTrack = -1;
            long durationUs = 0;
            int frameRate = 0;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    videoTrack = i;
                    try {
                        if (format.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = format.getLong(MediaFormat.KEY_DURATION);
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            frameRate = format.getInteger(MediaFormat.KEY_FRAME_RATE);
                        }
                    } catch (Exception ignored) {
                    }
                    break;
                }
            }
            if (durationUs > 0) return durationUs / 1000L;

            if (videoTrack >= 0) {
                extractor.selectTrack(videoTrack);
                ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
                long lastUs = 0;
                long lastDeltaUs = 0;
                int samples = 0;
                while (samples < 200_000) {
                    int size = extractor.readSampleData(buffer, 0);
                    if (size < 0) break;
                    long timeUs = extractor.getSampleTime();
                    if (timeUs >= 0) {
                        if (samples > 0) {
                            long delta = timeUs - lastUs;
                            if (delta > 0 && delta < 1_000_000) lastDeltaUs = delta;
                        }
                        lastUs = timeUs;
                    }
                    samples++;
                    if (!extractor.advance()) break;
                }
                if (samples > 0) {
                    long frameUs = frameRate > 0
                            ? (long) (1_000_000.0 / frameRate)
                            : (lastDeltaUs > 0 ? lastDeltaUs : 33_333L);
                    return (lastUs + frameUs) / 1000L;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                extractor.release();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    private static Bitmap frameAt(MediaMetadataRetriever retriever, long timeUs, int outW, int outH) {
        Bitmap bm = null;
        try {
            bm = retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, outW, outH);
        } catch (Throwable ignored) {
        }
        if (bm == null) {
            try {
                bm = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
            } catch (Throwable ignored) {
            }
        }
        if (bm == null) return null;
        return ensureSizeAndSoftware(bm, outW, outH);
    }

    private static Bitmap ensureSizeAndSoftware(Bitmap bm, int outW, int outH) {
        if (bm.getConfig() == Bitmap.Config.HARDWARE) {
            Bitmap copy = bm.copy(Bitmap.Config.ARGB_8888, false);
            bm.recycle();
            bm = copy;
        }
        if (bm.getWidth() != outW || bm.getHeight() != outH) {
            Bitmap scaled = Bitmap.createScaledBitmap(bm, outW, outH, true);
            if (scaled != bm) bm.recycle();
            bm = scaled;
        }
        if (bm.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap copy = bm.copy(Bitmap.Config.ARGB_8888, false);
            bm.recycle();
            bm = copy;
        }
        return bm;
    }

    private static int even(int value) {
        return (value / 2) * 2;
    }
}
