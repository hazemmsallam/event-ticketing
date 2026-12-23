package com.eventticketing.web.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class AdminAccess {
    private AdminAccess() {}

    static boolean allowed(String key, String provided) {
        return !key.isBlank() && provided != null && MessageDigest.isEqual(
                key.getBytes(StandardCharsets.UTF_8), provided.getBytes(StandardCharsets.UTF_8));
    }
}
