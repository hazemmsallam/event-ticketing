package com.eventticketing.web.admin;

import com.eventticketing.catalog.domain.ArchitectureTemplate;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.UnauthorizedException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/architecture-templates")
public class ArchitectureController {
    private final EntityManager em;
    private final String key;

    public ArchitectureController(EntityManager em, @Value("${BOOKING_ADMIN_KEY:}") String key) {
        this.em = em;
        this.key = key;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<ArchitectureTemplate>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(em.createQuery(
                "select a from ArchitectureTemplate a order by a.code", ArchitectureTemplate.class).getResultList());
    }

    @PutMapping("/{code}/enabled/{enabled:true|false}")
    @Transactional
    public ArchitectureTemplate toggle(@PathVariable String code, @PathVariable boolean enabled,
            @RequestHeader(value = "X-Admin-Key", required = false) String provided) {
        if (!AdminAccess.allowed(key, provided)) throw new UnauthorizedException("Administrator access required.");
        var template = em.find(ArchitectureTemplate.class, code, LockModeType.PESSIMISTIC_WRITE);
        if (template == null || !template.getCode().equals(code)) throw new BusinessRuleException("Unknown template.");
        if (!enabled && "STANDARD".equals(code)) throw new BusinessRuleException("Keep the default template enabled.");
        template.setEnabled(enabled);
        return template;
    }
}
