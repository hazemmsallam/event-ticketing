package com.eventticketing.catalog.domain;

import com.eventticketing.common.domain.AuditedEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/** The physical hall. Layouts share its identity and media, never their inventory. */
@Entity
@Table(name = "hall")
@Getter
@Setter
public class Venue extends AuditedEntity {
    @Id
    private Long id;

    @Column(nullable = false)
    private String name;
    private String address;

    @Column(name = "google_maps_url", length = 2048)
    private String googleMapsUrl;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "hall_type", nullable = false, length = 20)
    private HallType hallType = HallType.REGULAR;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "image_urls", columnDefinition = "json")
    private List<String> imageUrls;

    public List<String> getImageUrls() {
        return imageUrls == null ? List.of() : List.copyOf(imageUrls);
    }

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "video_ref", columnDefinition = "json")
    private HallLayout.VideoRef videoRef;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_layout_id")
    private HallLayout defaultLayout;

    public Long preferredLayoutId() {
        return defaultLayout == null ? id : defaultLayout.getId();
    }
}
