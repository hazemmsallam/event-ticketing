package com.eventticketing.catalog.dto;

import com.eventticketing.catalog.domain.HallLayout.VideoRef;
import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record HallVideo(VideoRef.Type type, String videoId, String url) {
    public static HallVideo from(VideoRef ref) {
        if (ref == null) return null;
        return switch (ref.type()) {
            case YOUTUBE -> new HallVideo(ref.type(), ref.id(), null);
            case SERVICE -> new HallVideo(ref.type(), null, "/uploads/" + ref.id() + ".mp4");
        };
    }
}
