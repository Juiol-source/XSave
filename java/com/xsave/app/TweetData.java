package com.xsave.app;

import java.util.ArrayList;

public final class TweetData {
    public String id = "";
    public String authorName = "";
    public String screenName = "";
    public String text = "";
    public final ArrayList<MediaItem> media = new ArrayList<>();

    public String canonicalUrl() {
        return "https://x.com/i/status/" + id;
    }
}
