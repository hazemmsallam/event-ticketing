package com.eventticketing.web.mobile;

import com.eventticketing.catalog.dto.ViewerBundle;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Map;

import static java.util.Map.entry;

/** Mobile bundles and legacy per-file requests share the same private release directory. */
@RestController
public class ViewerController {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final MediaType JS = MediaType.parseMediaType("application/javascript");
    private static final Map<String, MediaType> ASSETS = Map.ofEntries(
            entry("/v1/manifest.json", MediaType.APPLICATION_JSON),
            entry("/v1/index.html", MediaType.TEXT_HTML),
            entry("/v1/viewer.css", MediaType.parseMediaType("text/css")),
            entry("/v1/bridge.js", JS),
            entry("/v1/viewer.js", JS),
            entry("/v1/mobile-core.js", JS),
            entry("/v1/mobile-roman.js", JS),
            entry("/v1/mobile-ballroom.js", JS),
            entry("/v1/mobile-auditorium.js", JS),
            entry("/v1/venue-core.js", JS),
            entry("/v1/auditorium.js", JS),
            entry("/v1/studio-camera.js", JS),
            entry("/v1/studio-link.js", JS),
            entry("/v1/seat-input.js", JS),
            entry("/v1/seating-tiers.js", JS),
            entry("/v1/stage-guide.js", JS),
            entry("/v1/amman-theatre.js", JS),
            entry("/v1/theatre-scene.js", JS),
            entry("/v1/theatre-kit.js", JS),
            entry("/v1/venue/stone.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/stone-n.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/leaves.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/homes.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/homes-light.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/deck.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/rubble.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/vendor/three/OrbitControls.js", JS),
            entry("/v1/vendor/three/RoundedBoxGeometry.js", JS),
            entry("/v1/vendor/three/three.core.min.js", JS),
            entry("/v1/vendor/three/three.module.min.js", JS),
            entry("/v1/vendor/three/LICENSE", MediaType.TEXT_PLAIN),
            entry("/v1/ballroom.js", JS), entry("/v1/kit.js", JS),
            entry("/v1/venue/carpet.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/ceiling.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/facade.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/flowers.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/setting.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/stage.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/walls.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/linen.webp", MediaType.parseMediaType("image/webp")),
            entry("/v1/venue/linen.png", MediaType.IMAGE_PNG)
    );

    private final Path directory;

    public ViewerController(@Value("${app.viewer.directory}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    @GetMapping("/viewer/v1/bundles/{profile}.bin")
    public ResponseEntity<byte[]> bundle(@PathVariable String profile,
            @RequestHeader(value = HttpHeaders.ACCEPT_ENCODING, defaultValue = "") String encoding) {
        if (!ViewerBundle.supports(profile)) return ResponseEntity.notFound().build();
        boolean gzip = java.util.Arrays.stream(encoding.split(","))
                .anyMatch(part -> part.trim().equalsIgnoreCase("gzip"));
        String file = "/v1/bundles/" + profile + ".bin" + (gzip ? ".gz" : "");
        var result = read(file, MediaType.APPLICATION_OCTET_STREAM, 8 * 1024 * 1024);
        if (!result.getStatusCode().is2xxSuccessful()) return result;
        var response = ResponseEntity.ok().headers(result.getHeaders()).varyBy(HttpHeaders.ACCEPT_ENCODING);
        if (gzip) response.header(HttpHeaders.CONTENT_ENCODING, "gzip");
        return response.body(result.getBody());
    }

    // Own the entire namespace so unknown assets cannot fall through to a static handler.
    @GetMapping("/viewer/{*path}")
    public ResponseEntity<byte[]> asset(@PathVariable String path) {
        MediaType type = ASSETS.get(path);
        // Only deployment-owned modules in the dedicated v1 plugin directory.
        if (type == null && path.matches("/v1/plugins/[a-z][a-z0-9-]{0,47}-v1[.]js")) type = JS;
        if (type == null) {
            return ResponseEntity.notFound().build();
        }

        return read(path, type, path.equals("/v1/manifest.json") ? 65536 : MAX_BYTES);
    }

    private ResponseEntity<byte[]> read(String path, MediaType type, int limit) {
        try {
            Path root = directory.toRealPath();
            Path file = root.resolve(path.substring(1));
            if (!file.toRealPath().equals(file) || !Files.isRegularFile(file)) {
                return ResponseEntity.notFound().build();
            }
            long size = Files.size(file);
            if (size == 0 || size > limit) {
                return ResponseEntity.status(503).build();
            }
            try (var input = Files.newInputStream(file)) {
                byte[] bytes = input.readNBytes((int) size);
                if (bytes.length != size || input.read() != -1) {
                    return ResponseEntity.status(503).build();
                }
                return ResponseEntity.ok()
                        .contentType(type)
                        .cacheControl(CacheControl.noStore())
                        .header("X-Content-Type-Options", "nosniff")
                        .header("Content-Security-Policy", "default-src 'none'; media-src 'self'; script-src 'self'; "
                                + "style-src 'self'; img-src 'self' data: blob:; base-uri 'none'; "
                                + "form-action 'none'; frame-ancestors 'none'")
                        .body(bytes);
            }
        } catch (NoSuchFileException missing) {
            return ResponseEntity.notFound().build();
        } catch (IOException unavailable) {
            return ResponseEntity.status(503).build();
        }
    }
}
