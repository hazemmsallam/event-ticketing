package com.eventticketing.catalog.domain;

import jakarta.persistence.*;
import lombok.Getter;

/** A model identifier, never an executable URL. The v1 host owns the module contract. */
@Entity
@Table(name = "architecture_template")
@Getter
public class ArchitectureTemplate {
    @Id @Column(length = 32) private String code;
    @Column(name = "display_name", nullable = false, length = 80) private String displayName;
    @Column(name = "renderer_key", nullable = false, length = 48) private String rendererKey;
    @Column(name = "renderer_version", nullable = false) private int rendererVersion;
    @Column(length = 64) private String thumbnail;
    @Column(nullable = false) private boolean enabled;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "architecture_template_hall_type", joinColumns = @JoinColumn(name = "template_code"))
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "hall_type", length = 20, nullable = false)
    private java.util.Set<HallType> hallTypes = new java.util.HashSet<>();

    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
