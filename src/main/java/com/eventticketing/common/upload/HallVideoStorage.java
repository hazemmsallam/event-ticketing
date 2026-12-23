package com.eventticketing.common.upload;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** File IDs are immutable, random 32-character lowercase hex strings. */
public interface HallVideoStorage {
    String store(long hallId, InputStream input, long size) throws IOException;
    void delete(String fileId);

    /** File size in bytes, or -1 if the file no longer exists. */
    long size(String fileId);
    void write(String fileId, long offset, long length, OutputStream output) throws IOException;
}
