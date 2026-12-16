package com.xsave.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves a public X/Twitter status without cookies. It first asks the same
 * public syndication endpoint used by embedded tweets, then falls back to the
 * FxTwitter public API if the syndication response is empty or blocked.
 */
public final class TwitterParser {
    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    private static final Pattern STATUS_LINK = Pattern.compile(
            "(?i)(?:https?://)?(?:[\\w-]+\\.)*(?:twitter|x|fxtwitter|vxtwitter|fixupx|fixvx|nitter)"
                    + "\\.[a-z]{2,}/(?:[^\\s/]+|i/web)/status(?:es)?/(\\d{1,25})");
    private static final Pattern TCO_LINK = Pattern.compile("(?i)https?://t\\.co/[A-Za-z0-9]+");
    private static final Pattern TRAILING_TCO = Pattern.compile("(?s)\\s*https?://t\\.co/[A-Za-z0-9]+\\s*$");

    private TwitterParser() {}

    public static TweetData parse(String rawInput) throws IOException {
        if (rawInput == null || rawInput.trim().isEmpty()) {
            throw new IOException("请先粘贴一条推文链接");
        }
        String input = rawInput.trim();
        String statusId = findStatusId(input);
        if (statusId == null) {
            String resolved = resolveShortLinks(input);
            statusId = findStatusId(resolved);
        }
        if (statusId == null) {
            throw new IOException("没有识别到推文链接，请确认复制的是单条推文的链接");
        }
        final String id = statusId;

        boolean sawNetworkError = false;
        boolean sawTimeout = false;
        boolean sawNoMedia = false;
        boolean sawAuth = false;
        boolean sawServer = false;
        int lastHttpError = 0;
        String lastMessage = null;

        // Same endpoints and same order as before. The short timeouts only make
        // sure all three attempts can finish inside the 10-second UI limit.
        String[] hosts = {"cdn.syndication.twimg.com", "cdn.syndication.x.com"};
        String token = tokenFor(id);
        for (String host : hosts) {
            try {
                String url = "https://" + host + "/tweet-result?id=" + id
                        + "&lang=zh-cn&token=" + token;
                JSONObject root = getJson(url, "https://platform.twitter.com/", 1_500, 2_500);
                TweetData data = parseSyndication(root, id);
                if (data != null && !data.media.isEmpty()) return data;
                if (data != null) sawNoMedia = true;
            } catch (HttpStatusException e) {
                lastHttpError = e.status;
                if (e.status == 401 || e.status == 403) sawAuth = true;
                if (e.status >= 500) sawServer = true;
            } catch (SocketTimeoutException e) {
                sawTimeout = true;
                sawNetworkError = true;
            } catch (UnknownHostException e) {
                sawNetworkError = true;
            } catch (SocketException e) {
                sawNetworkError = true;
                if (lastMessage == null) lastMessage = e.getMessage();
            } catch (IOException e) {
                if (lastMessage == null) lastMessage = e.getMessage();
            } catch (JSONException e) {
                if (lastMessage == null) lastMessage = "推文数据格式异常";
            }
        }

        try {
            JSONObject root = getJson("https://api.fxtwitter.com/status/" + id,
                    "https://x.com/", 3_000, 8_000);
            TweetData data = parseFx(root, id);
            if (data != null && !data.media.isEmpty()) return data;
            if (data != null) sawNoMedia = true;
        } catch (HttpStatusException e) {
            lastHttpError = e.status;
            if (e.status == 401 || e.status == 403) sawAuth = true;
            if (e.status >= 500) sawServer = true;
        } catch (SocketTimeoutException e) {
            sawTimeout = true;
            sawNetworkError = true;
        } catch (UnknownHostException e) {
            sawNetworkError = true;
        } catch (SocketException e) {
            sawNetworkError = true;
            if (lastMessage == null) lastMessage = e.getMessage();
        } catch (IOException e) {
            if (lastMessage == null) lastMessage = e.getMessage();
        } catch (JSONException e) {
            if (lastMessage == null) lastMessage = "推文数据格式异常";
        }

        if (sawNoMedia) {
            throw new IOException("这条推文里没有可保存的视频或 GIF");
        }
        if (lastHttpError == 404) {
            throw new IOException("推文不存在、已删除或受保护");
        }
        if (sawAuth) {
            throw new IOException("解析受限，请确认推文可公开访问后再试");
        }
        if (sawTimeout) {
            throw new IOException("请求超时，请检查网络 / VPN 后再试");
        }
        if (sawNetworkError) {
            throw new IOException("网络连接失败，请检查网络 / VPN 后再试");
        }
        if (sawServer) {
            throw new IOException("解析服务暂时不可用，请稍后再试");
        }
        if (lastMessage != null && !lastMessage.isEmpty()) {
            throw new IOException(lastMessage);
        }
        throw new IOException("解析失败，请检查网络后重试");
    }

    public static String extractFirstUrl(String text) {
        if (text == null) return null;
        Matcher matcher = TCO_LINK.matcher(text);
        if (matcher.find()) return matcher.group();
        matcher = Pattern.compile("https?://\\S+").matcher(text);
        if (matcher.find()) return matcher.group();
        return null;
    }

    public static String findStatusId(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.matches("\\d{5,25}")) return trimmed;
        Matcher matcher = STATUS_LINK.matcher(text);
        if (matcher.find()) return matcher.group(1);
        return null;
    }

    private static String resolveShortLinks(String text) {
        StringBuilder combined = new StringBuilder(text);
        Matcher matcher = TCO_LINK.matcher(text);
        int count = 0;
        while (matcher.find() && count < 3) {
            count++;
            String resolved = resolveRedirect(matcher.group());
            if (resolved != null) combined.append('\n').append(resolved);
        }
        return combined.toString();
    }

    private static String resolveRedirect(String url) {
        String current = url;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5_000);
                conn.setReadTimeout(5_000);
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Range", "bytes=0-0");
                int code = conn.getResponseCode();
                String location = conn.getHeaderField("Location");
                if (code >= 300 && code < 400 && location != null) {
                    current = new URL(new URL(current), location).toString();
                    continue;
                }
                return current;
            } catch (Exception ignored) {
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return current;
    }

    private static JSONObject getJson(String url, String referer) throws IOException, JSONException {
        return getJson(url, referer, 3_000, 7_000);
    }

    private static JSONObject getJson(String url, String referer, int connectTimeoutMs,
                                      int readTimeoutMs) throws IOException, JSONException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json,text/plain,*/*");
            conn.setRequestProperty("Referer", referer);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new HttpStatusException(code);
            }
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readAll(in);
            }
            return new JSONObject(body);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        int total = 0;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > 4 * 1024 * 1024) throw new IOException("响应内容过大");
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    /** The little base-36 token algorithm used by embedded-tweet clients. */
    static String tokenFor(String id) {
        try {
            double value = Double.parseDouble(id) / 1e15 * Math.PI;
            long integer = (long) value;
            double fraction = value - integer;
            StringBuilder sb = new StringBuilder(Long.toString(integer, 36));
            for (int i = 0; i < 30 && fraction > 0; i++) {
                fraction *= 36;
                int digit = (int) fraction;
                if (digit < 0) digit = 0;
                if (digit > 35) digit = 35;
                sb.append(Character.forDigit(digit, 36));
                fraction -= digit;
            }
            String token = sb.toString().replace("0", "");
            return token.isEmpty() ? "1" : token;
        } catch (Exception e) {
            return "1";
        }
    }

    private static TweetData parseSyndication(JSONObject root, String id) throws JSONException {
        if (root == null) return null;
        TweetData data = new TweetData();
        data.id = id;

        JSONObject user = root.optJSONObject("user");
        if (user != null) {
            data.authorName = user.optString("name", "").trim();
            data.screenName = user.optString("screen_name", "").trim();
        }
        data.text = cleanText(root.optString("text", ""));

        JSONArray details = root.optJSONArray("mediaDetails");
        int index = 0;
        if (details != null) {
            for (int i = 0; i < details.length(); i++) {
                JSONObject m = details.optJSONObject(i);
                if (m == null) continue;
                String type = m.optString("type", "");
                boolean gif = "animated_gif".equals(type);
                boolean video = "video".equals(type);
                if (!gif && !video) continue;

                JSONObject info = m.optJSONObject("video_info");
                if (info == null) continue;
                JSONArray variants = info.optJSONArray("variants");
                if (variants == null) continue;

                String bestUrl = null;
                int bestBitrate = Integer.MIN_VALUE;
                for (int j = 0; j < variants.length(); j++) {
                    JSONObject variant = variants.optJSONObject(j);
                    if (variant == null) continue;
                    String vUrl = variant.optString("url", "");
                    String contentType = variant.optString("content_type", "");
                    if (vUrl.isEmpty() || !(contentType.contains("mp4") || vUrl.contains(".mp4"))) continue;
                    int bitrate = variant.optInt("bitrate", 0);
                    if (bestUrl == null || bitrate > bestBitrate) {
                        bestUrl = vUrl;
                        bestBitrate = bitrate;
                    }
                }
                if (bestUrl == null) continue;

                MediaItem item = new MediaItem();
                item.gif = gif;
                item.videoUrl = bestUrl;
                item.thumbUrl = m.optString("media_url_https", "");
                JSONObject original = m.optJSONObject("original_info");
                if (original != null) {
                    item.width = original.optInt("width", 0);
                    item.height = original.optInt("height", 0);
                }
                item.durationMs = info.optLong("duration_millis", 0);
                item.index = index++;
                data.media.add(item);
            }
        }

        if (data.authorName.isEmpty()) data.authorName = "X 用户";
        return data;
    }

    private static TweetData parseFx(JSONObject root, String id) throws JSONException, IOException {
        if (root == null) return null;
        int code = root.optInt("code", 200);
        if (code != 200) throw new IOException(root.optString("message", "解析失败"));
        JSONObject tweet = root.optJSONObject("tweet");
        if (tweet == null) return null;

        TweetData data = new TweetData();
        data.id = id;
        JSONObject author = tweet.optJSONObject("author");
        if (author != null) {
            data.authorName = author.optString("name", "").trim();
            data.screenName = author.optString("screen_name", "").trim();
        }
        data.text = cleanText(tweet.optString("text", ""));

        JSONObject media = tweet.optJSONObject("media");
        JSONArray items = media != null ? media.optJSONArray("all") : null;
        if (items == null && media != null) items = media.optJSONArray("videos");
        int index = 0;
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject m = items.optJSONObject(i);
                if (m == null) continue;
                String type = m.optString("type", "");
                boolean gif = "gif".equals(type) || "animated_gif".equals(type);
                boolean video = "video".equals(type);
                if (!gif && !video) continue;

                String bestUrl = m.optString("url", "");
                if (bestUrl.isEmpty()) {
                    JSONArray formats = m.optJSONArray("formats");
                    int bestBitrate = Integer.MIN_VALUE;
                    if (formats != null) {
                        for (int j = 0; j < formats.length(); j++) {
                            JSONObject f = formats.optJSONObject(j);
                            if (f == null) continue;
                            String container = f.optString("container", "");
                            String u = f.optString("url", "");
                            if (u.isEmpty() || !(container.contains("mp4") || u.contains(".mp4"))) continue;
                            int bitrate = f.optInt("bitrate", 0);
                            if (bestUrl.isEmpty() || bitrate > bestBitrate) {
                                bestUrl = u;
                                bestBitrate = bitrate;
                            }
                        }
                    }
                }
                if (bestUrl.isEmpty()) continue;

                MediaItem item = new MediaItem();
                item.gif = gif;
                item.videoUrl = bestUrl;
                item.thumbUrl = m.optString("thumbnail_url", "");
                item.width = m.optInt("width", 0);
                item.height = m.optInt("height", 0);
                item.durationMs = Math.round(m.optDouble("duration", 0) * 1000.0);
                item.index = index++;
                data.media.add(item);
            }
        }
        if (data.authorName.isEmpty()) data.authorName = "X 用户";
        return data;
    }

    private static String cleanText(String text) {
        if (text == null) return "";
        String cleaned = text.trim();
        for (int i = 0; i < 3; i++) {
            String next = TRAILING_TCO.matcher(cleaned).replaceFirst("").trim();
            if (next.equals(cleaned)) break;
            cleaned = next;
        }
        return cleaned;
    }

    private static final class HttpStatusException extends IOException {
        final int status;

        HttpStatusException(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }
}
