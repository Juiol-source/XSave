package com.xsave.app;

public final class MediaItem {
    public boolean gif;
    public String videoUrl;
    public String thumbUrl;
    public int width;
    public int height;
    public long durationMs;
    public int index;

    public String resolutionText() {
        if (width > 0 && height > 0) return width + "×" + height;
        return "";
    }

    public String durationText() {
        if (durationMs <= 0) return "";
        long totalSeconds = Math.max(1, Math.round(durationMs / 1000.0));
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds;
    }

    public String infoText() {
        StringBuilder sb = new StringBuilder(gif ? "GIF 动画" : "视频");
        if (width > 0 && height > 0) {
            sb.append(" · ").append(width).append("×").append(height);
        }
        if (durationMs > 0) {
            sb.append(" · ").append(durationText());
        } else if (gif) {
            sb.append(" · 循环播放");
        }
        return sb.toString();
    }

    public boolean canConvertToGif() {
        if (gif) return true;
        return durationMs > 0 && durationMs <= VideoToGifConverter.MAX_DURATION_MS;
    }
}
