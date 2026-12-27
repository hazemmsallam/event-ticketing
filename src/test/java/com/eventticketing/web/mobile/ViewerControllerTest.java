package com.eventticketing.web.mobile;

import com.eventticketing.common.exception.GlobalExceptionHandler;
import com.eventticketing.catalog.dto.ViewerBundle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ViewerControllerTest {
    @TempDir Path root;
    private MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        Files.createDirectories(root.resolve("v1/venue"));
        Files.createDirectories(root.resolve("v1/vendor/three"));
        mvc = MockMvcBuilders.standaloneSetup(new ViewerController(root.toString()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void servesExactBytesFromPrivateDirectoryOnExistingAndroidRoutes() throws Exception {
        checkAsset("manifest.json", "application/json");
        checkAsset("index.html", "text/html");
        checkAsset("viewer.css", "text/css");
        for (String module : new String[]{"viewer","mobile-core","mobile-roman","mobile-ballroom",
                "mobile-auditorium","venue-core","auditorium"}) {
            checkAsset(module + ".js", "application/javascript");
        }
        checkAsset("vendor/three/three.module.min.js", "application/javascript");
        checkAsset("venue/linen.png", "image/png");
        checkAsset("ballroom.js", "application/javascript");
        checkAsset("kit.js", "application/javascript");
        checkAsset("theatre-kit.js", "application/javascript");
        checkAsset("theatre-scene.js", "application/javascript");
        for (String texture : new String[]{"carpet","ceiling","facade","flowers","linen","setting","stage","walls",
                "deck","homes","homes-light","leaves","rubble","stone","stone-n"}) {
            checkAsset("venue/" + texture + ".webp", "image/webp");
        }
    }

    private void checkAsset(String name, String mime) throws Exception {
        byte[] bytes = {0, 5, 13, -1, 45, -84};
        Files.write(root.resolve("v1/" + name), bytes);
        mvc.perform(get("/viewer/v1/" + name))
                .andExpect(handler().handlerType(ViewerController.class))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().contentTypeCompatibleWith(mime))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void rejectsUnlistedFilesAndMissingAssetsWithoutStaticFallback() throws Exception {
        Files.writeString(root.resolve("v1/private.js"), "not for clients");
        for (String path : new String[]{"v1/private.js", "v1/index.html", "v2/viewer.js",
                "v1/venue/../private.js", "v1/", "v1/venue/linen.png"}) {
            mvc.perform(get("/viewer/" + path))
                    .andExpect(handler().handlerType(ViewerController.class))
                    .andExpect(status().isNotFound())
                    .andExpect(content().bytes(new byte[0]));
        }
    }

    @Test
    void sendsOnlyKnownPrebuiltProfilesWithNegotiatedEncoding() throws Exception {
        var folder = Files.createDirectories(root.resolve("v1/bundles"));
        Files.writeString(folder.resolve("stadium.bin"), "raw");
        Files.writeString(folder.resolve("stadium.bin.gz"), "compressed");
        Files.writeString(folder.resolve("private.bin"), "unlisted");
        String prefix = "/viewer/v1/bundles/";
        mvc.perform(get(prefix + "stadium.bin").header("Accept-Encoding","br, gzip"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Encoding","gzip"))
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().contentType("application/octet-stream"))
                .andExpect(content().string("compressed"));
        mvc.perform(get(prefix + "stadium.bin").header("Accept-Encoding","gzip;q=0"))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("Content-Encoding"))
                .andExpect(content().string("raw"));
        for (String file : new String[]{"private.bin","stadium.bin.gz","roman.bin","manifest.json"})
            mvc.perform(get(prefix + file)).andExpect(status().isNotFound());
        org.junit.jupiter.api.Assertions.assertEquals("plan",ViewerBundle.select(false,false,"stadium",1));
        org.junit.jupiter.api.Assertions.assertEquals("stadium",ViewerBundle.select(false,true,"stadium",1));
        org.junit.jupiter.api.Assertions.assertEquals("roman",ViewerBundle.select(true,false,"roman",1));
        org.junit.jupiter.api.Assertions.assertNull(ViewerBundle.select(true,false,"future",1));
    }

    @Test
    void readsUpdatesWithoutRestartAndRefusesEmptyOrOversizedContent() throws Exception {
        Files.write(root.resolve("v1/manifest.json"), new byte[65537]);
        mvc.perform(get("/viewer/v1/manifest.json")).andExpect(status().isServiceUnavailable());
        Path file = root.resolve("v1/viewer.js");
        Files.createFile(file);
        mvc.perform(get("/viewer/v1/viewer.js")).andExpect(status().isServiceUnavailable());
        Files.writeString(file, "new version");
        mvc.perform(get("/viewer/v1/viewer.js"))
                .andExpect(status().isOk()).andExpect(content().string("new version"));
        Files.write(file, new byte[4 * 1024 * 1024 + 1]);
        mvc.perform(get("/viewer/v1/viewer.js")).andExpect(status().isServiceUnavailable());
    }
}
