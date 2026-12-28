package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.ArchitectureTemplate;
import com.eventticketing.catalog.domain.HallType;
import com.eventticketing.catalog.repository.HallLayoutRepository;
import com.eventticketing.common.exception.BusinessRuleException;

/** Checks compatibility under the template lock. */
@lombok.RequiredArgsConstructor
final class ArchitecturePolicy {
    private final HallLayoutRepository hallRepository;

    static final String BUILT_STADIUM = "CUSTOM_STADIUM";

    void requireCompatible(ArchitectureTemplate template, HallType type) {
        if (!template.getHallTypes().contains(type)) {
            throw new BusinessRuleException("Architecture template is incompatible with this hall type. Choose a compatible template.");
        }
    }

    ArchitectureTemplate requireEnabledTemplate(String code, HallType type) {
        ArchitectureTemplate template = hallRepository.lockTemplate(code)
                .filter(t -> t.isEnabled() && code.equals(t.getCode()) && t.getRendererVersion() == 1
                        && t.getRendererKey().matches("[a-z][a-z0-9-]{0,47}"))
                .orElseThrow(() -> new BusinessRuleException("Architecture template is unavailable. Choose another template."));
        requireCompatible(template, type);
        return template;
    }
}
