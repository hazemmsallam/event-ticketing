package com.eventticketing.catalog.dto;

import java.util.List;

/** A bounded set of small JPEG adverts, and at most one screen video. */
public record StadiumMedia(List<String> images, String youtubeId, String mp4Url) {
    public StadiumMedia(List<String> images, String youtubeId) {
        this(images, youtubeId, null);
    }

    public boolean uploaded() {
        return mp4Url != null && mp4Url.matches("/uploads/stadium-[0-9a-f]{32}[.]mp4");
    }

    private static boolean validVideo(String value) {
        if (value.length() > 2048) return false;
        if (value.matches("/uploads/stadium-[0-9a-f]{32}[.]mp4")) return true;
        var uri = java.net.URI.create(value);
        return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                && uri.getFragment() == null && uri.getPath().toLowerCase(java.util.Locale.ROOT).endsWith(".mp4");
    }

    public StadiumMedia {
        images = List.copyOf(images);
        if ((mp4Url != null && (youtubeId != null || !validVideo(mp4Url))) || images.size() > 4 || images.stream().anyMatch(s -> s.length() > 85000)
                || (youtubeId != null && !youtubeId.matches("[a-zA-Z0-9_-]{11}"))) {
            throw new IllegalArgumentException("Invalid stadium media.");
        }
    }
}
