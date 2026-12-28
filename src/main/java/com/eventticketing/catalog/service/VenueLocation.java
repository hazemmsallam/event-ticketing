package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.common.exception.BusinessRuleException;

/** Validates public map links and retains the previous pin for older clients. */
final class VenueLocation {
    private VenueLocation() {}

    // A missing field from an older client preserves the pin. An empty field explicitly clears it.
    static void setLocation(HallLayout hall, String address, String link) {
        String label = address == null ? "" : address.strip();
        if (label.length() > 255 || label.matches("(?i)^https?://.*")) {
            throw new BusinessRuleException("Enter a street address and put the link in Google Maps.");
        }
        hall.setAddress(label.isEmpty() ? null : label);
        if (link == null) return;
        String url = link.strip();
        if (!url.isEmpty() && !isGoogleMapsLink(url)) {
            throw new BusinessRuleException("Paste a valid Google Maps location link.");
        }
        if (!url.isEmpty() && label.isEmpty()) {
            throw new BusinessRuleException("Enter the address to show on mobile.");
        }
        hall.venue().setGoogleMapsUrl(url.isEmpty() ? null : url);
    }

    static boolean isGoogleMapsLink(String value) {
        if (value == null || value.length() > 2048) return false;
        try {
            var uri = java.net.URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getPort() != -1) return false;
            String path = uri.getRawPath();
            boolean query = uri.getRawQuery() != null && !uri.getRawQuery().isBlank();
            return switch (uri.getHost().toLowerCase(java.util.Locale.ROOT)) {
                case "maps.app.goo.gl" -> path.matches("/[A-Za-z0-9_-]+/?");
                case "goo.gl" -> path.matches("/maps/[A-Za-z0-9_-]+/?");
                case "maps.google.com", "maps.google.jo" ->
                        (path.isEmpty() || path.equals("/")) && query || hasMapTarget(path, query);
                case "google.com", "www.google.com", "google.jo", "www.google.jo" -> hasMapTarget(path, query);
                default -> false;
            };
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean hasMapTarget(String path, boolean query) {
        return path.startsWith("/maps/") && path.length() > 6
                || (path.equals("/maps") || path.equals("/maps/")) && query;
    }
}
