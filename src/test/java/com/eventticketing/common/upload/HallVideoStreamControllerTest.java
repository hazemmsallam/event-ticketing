package com.eventticketing.common.upload;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HallVideoStreamControllerTest {
    private static final String ID = "0123456789abcdef".repeat(2);
    private static final String PATH = "/uploads/" + ID + ".mp4";
    private final HallVideoStorage files = mock(HallVideoStorage.class, withSettings().mockMaker(MockMakers.PROXY));
    private MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        mvc = MockMvcBuilders.standaloneSetup(new HallVideoStreamController(files)).build();
        when(files.size(ID)).thenReturn(10L);
        doAnswer(call -> {
            int start = Math.toIntExact(call.<Long>getArgument(1));
            int length = Math.toIntExact(call.<Long>getArgument(2));
            call.<OutputStream>getArgument(3).write("0123456789".getBytes(StandardCharsets.US_ASCII), start, length);
            return null;
        }).when(files).write(eq(ID), anyLong(), anyLong(), any());
    }

    @Test void fullResponseAndSingleRangesHaveExactHeadersAndBytes() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(content().contentType("video/mp4"))
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(header().string("Content-Length", "10"))
                .andExpect(content().string("0123456789"));
        mvc.perform(get(PATH).header("Range", "bytes=2-4")).andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 2-4/10"))
                .andExpect(header().string("Content-Length", "3")).andExpect(content().string("234"));
        mvc.perform(get(PATH).header("Range", "bytes=8-")).andExpect(status().isPartialContent())
                .andExpect(content().string("89"));
        mvc.perform(get(PATH).header("Range", "bytes=-3")).andExpect(status().isPartialContent())
                .andExpect(content().string("789"));
        mvc.perform(get(PATH).header("Range", "bytes=9-99")).andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 9-9/10")).andExpect(content().string("9"));
    }

    @Test void headAndMissingFileUseOnlyMetadata() throws Exception {
        mvc.perform(head(PATH)).andExpect(status().isOk()).andExpect(header().string("Content-Length", "10"))
                .andExpect(content().string(""));
        mvc.perform(head(PATH).header("Range", "bytes=1-2")).andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 1-2/10")).andExpect(content().string(""));
        when(files.size(ID)).thenReturn(-1L);
        mvc.perform(get(PATH)).andExpect(status().isNotFound());
        verify(files, never()).write(anyString(), anyLong(), anyLong(), any());
    }

    @Test void rejectsMultipleMalformedAndUnsatisfiableRangesWithoutReadingContent() throws Exception {
        for (String range : List.of("bytes=1-3,5-8", "items=0-1", "bytes=10-", "bytes=8-4", "bytes=-0", "bytes=x-y")) {
            mvc.perform(get(PATH).header("Range", range)).andExpect(status().isRequestedRangeNotSatisfiable())
                    .andExpect(header().string("Content-Range", "bytes */10")).andExpect(content().string(""));
        }
        verify(files, never()).write(anyString(), anyLong(), anyLong(), any());
    }
}
