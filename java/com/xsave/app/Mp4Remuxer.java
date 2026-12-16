package com.xsave.app;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.util.MediaFormatUtil;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.DefaultExtractorInput;
import androidx.media3.extractor.DiscardingTrackOutput;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.mp4.Mp4Extractor;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Remuxes X's "Twitter-vork mux" GIF MP4 (which Android's platform extractor
 * cannot open) into a normal MP4 using Media3's Mp4Extractor and the platform
 * MediaMuxer. Compressed samples are copied unchanged; nothing is re-encoded.
 * Adapted from Piko's Media3GifRemuxer (GPL-3.0), which uses AndroidX
 * Media3 (Apache-2.0). This project is distributed under GPL-3.0.
 */
@UnstableApi
final class Mp4Remuxer {
    private static final int MAX_SAMPLE_BYTES = 64 * 1024 * 1024;

    interface SampleSink {
        void format(int trackId, Format format);

        void start();

        void sample(int trackId, long timeUs, int flags, ByteBuffer data);
    }

    private Mp4Remuxer() {
    }

    static void remux(File source, File destination) throws IOException {
        MediaMuxer muxer = new MediaMuxer(destination.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            extract(source, new FrameworkSink(muxer));
            muxer.stop();
        } catch (RuntimeException e) {
            throw new IOException("媒体重新封装失败", e);
        } finally {
            muxer.release();
        }
    }

    private static void extract(File source, SampleSink sink) throws IOException {
        Mp4Extractor extractor = new Mp4Extractor();
        BridgeOutput output = new BridgeOutput(sink);
        try (RandomAccessFile inputFile = new RandomAccessFile(source, "r")) {
            long sourceBytes = inputFile.length();
            DataReader reader = new DataReader() {
                @Override
                public int read(byte[] data, int offset, int length) throws IOException {
                    return inputFile.read(data, offset, length);
                }
            };
            DefaultExtractorInput input = new DefaultExtractorInput(reader, 0, sourceBytes);
            extractor.init(output);
            PositionHolder position = new PositionHolder();
            while (true) {
                int result = extractor.read(input, position);
                if (result == Extractor.RESULT_END_OF_INPUT) break;
                if (result == Extractor.RESULT_SEEK) {
                    if (position.position < 0 || position.position > sourceBytes) {
                        throw new IOException("MP4 读取位置异常");
                    }
                    inputFile.seek(position.position);
                    input = new DefaultExtractorInput(reader, position.position, sourceBytes);
                }
            }
            output.finish();
        } finally {
            extractor.release();
        }
    }

    private static final class FrameworkSink implements SampleSink {
        private final MediaMuxer muxer;
        private final Map<Integer, Integer> outputTracks = new LinkedHashMap<>();
        private final MediaCodec.BufferInfo sampleInfo = new MediaCodec.BufferInfo();

        FrameworkSink(MediaMuxer muxer) {
            this.muxer = muxer;
        }

        @Override
        public void format(int trackId, Format format) {
            MediaFormat platformFormat = MediaFormatUtil.createMediaFormatFromFormat(format);
            if (format.sampleMimeType != null && format.sampleMimeType.startsWith("video/")) {
                muxer.setOrientationHint(format.rotationDegrees);
            }
            outputTracks.put(trackId, muxer.addTrack(platformFormat));
        }

        @Override
        public void start() {
            muxer.start();
        }

        @Override
        public void sample(int trackId, long timeUs, int flags, ByteBuffer data) {
            Integer outputTrack = outputTracks.get(trackId);
            if (outputTrack == null) throw new IllegalStateException("未知轨道 " + trackId);
            int platformFlags = (flags & C.BUFFER_FLAG_KEY_FRAME) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            sampleInfo.set(data.position(), data.remaining(), timeUs, platformFlags);
            muxer.writeSampleData(outputTrack, data, sampleInfo);
        }
    }

    private static final class BridgeOutput implements ExtractorOutput {
        private final SampleSink sink;
        private final Map<Integer, BridgeTrack> tracks = new LinkedHashMap<>();
        private boolean started;

        BridgeOutput(SampleSink sink) {
            this.sink = sink;
        }

        @Override
        public TrackOutput track(int id, int type) {
            if (started) throw new IllegalStateException("轨道出现在封装开始之后");
            if (type != C.TRACK_TYPE_VIDEO && type != C.TRACK_TYPE_AUDIO) {
                return new DiscardingTrackOutput();
            }
            BridgeTrack previous = tracks.get(id);
            if (previous != null) {
                if (previous.type != type) throw new IllegalStateException("轨道类型变化: " + id);
                return previous;
            }
            BridgeTrack track = new BridgeTrack(id, type, this);
            tracks.put(id, track);
            return track;
        }

        @Override
        public void endTracks() {
            if (started) throw new IllegalStateException("重复的轨道结束标记");
            int videoTracks = 0;
            for (BridgeTrack track : tracks.values()) {
                if (track.format == null) throw new IllegalStateException("轨道格式缺失: " + track.id);
                if (track.type == C.TRACK_TYPE_VIDEO) videoTracks++;
            }
            if (videoTracks < 1) throw new IllegalStateException("没有找到视频轨道");
            sink.start();
            started = true;
        }

        @Override
        public void seekMap(SeekMap seekMap) {
        }

        void finish() throws IOException {
            if (!started) throw new IOException("没有找到可用的视频轨道");
            for (BridgeTrack track : tracks.values()) {
                if (track.samples == 0 || track.pendingBytes != 0) {
                    throw new IOException("轨道数据不完整: " + track.id);
                }
            }
        }
    }

    private static final class BridgeTrack implements TrackOutput {
        final int id;
        final int type;
        final BridgeOutput output;
        Format format;
        byte[] pending = new byte[64 * 1024];
        int pendingBytes;
        long samples;
        long bytes;

        BridgeTrack(int id, int type, BridgeOutput output) {
            this.id = id;
            this.type = type;
            this.output = output;
        }

        @Override
        public void format(Format format) {
            if (this.format != null) {
                if (!this.format.equals(format)) throw new IllegalStateException("轨道格式发生变化: " + id);
                return;
            }
            if (output.started || format.sampleMimeType == null || format.drmInitData != null) {
                throw new IllegalStateException("不支持或已加密的轨道: " + id);
            }
            this.format = format;
            output.sink.format(id, format);
        }

        @Override
        public int sampleData(DataReader input, int length, boolean allowEndOfInput, int sampleDataPart)
                throws IOException {
            reserve(length, sampleDataPart);
            int read = input.read(pending, pendingBytes, length);
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT;
                throw new EOFException("MP4 样本被截断");
            }
            if (read == 0 && length > 0) throw new IOException("读取样本没有进展");
            pendingBytes += read;
            return read;
        }

        @Override
        public void sampleData(ParsableByteArray data, int length, int sampleDataPart) {
            reserve(length, sampleDataPart);
            data.readBytes(pending, pendingBytes, length);
            pendingBytes += length;
        }

        @Override
        public void sampleMetadata(long timeUs, int flags, int size, int offset, CryptoData cryptoData) {
            if (!output.started || format == null || cryptoData != null
                    || (flags & C.BUFFER_FLAG_ENCRYPTED) != 0) {
                throw new IllegalStateException("未准备或已加密的样本: " + id);
            }
            if (size <= 0 || offset < 0 || offset > pendingBytes || size > pendingBytes - offset) {
                throw new IllegalStateException("样本范围无效: " + id);
            }
            int start = pendingBytes - offset - size;
            if (start != 0) throw new IllegalStateException("存在未消费的样本字节: " + id);
            output.sink.sample(id, timeUs, flags, ByteBuffer.wrap(pending, start, size));
            samples++;
            bytes += size;
            System.arraycopy(pending, pendingBytes - offset, pending, 0, offset);
            pendingBytes = offset;
        }

        private void reserve(int extraBytes, int sampleDataPart) {
            if (sampleDataPart != SAMPLE_DATA_PART_MAIN || extraBytes < 0
                    || extraBytes > MAX_SAMPLE_BYTES - pendingBytes) {
                throw new IllegalStateException("不支持或过大的样本: " + id);
            }
            int required = pendingBytes + extraBytes;
            if (required > pending.length) {
                pending = Arrays.copyOf(pending,
                        Math.max(required, Math.min(MAX_SAMPLE_BYTES, pending.length * 2)));
            }
        }
    }
}
