package com.example.dnova;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.ui.common.TimeFormatter;

import org.junit.Test;

/**
 * Verifies DNOVA BuildConfig wiring, protocol safety bounds, and UI byte/speed formatting.
 */
public class ExampleUnitTest {

    @Test
    public void buildConfigAndProtocolBoundsAreSafe() {
        assertEquals("https://dnova-endpoints.vercel.app", BuildConfig.API_BASE_URL);
        assertTrue(BuildConfig.DEFAULT_P2P_PORT > 1024 && BuildConfig.DEFAULT_P2P_PORT < 65535);
        assertTrue(DnovaConstants.FILE_CHUNK_SIZE_BYTES < DnovaConstants.MAX_FRAME_SIZE_BYTES);
        assertEquals(30_000L, DnovaConstants.PRESENCE_HEARTBEAT_INTERVAL_MS);
    }

    @Test
    public void timeFormatterFormatsBytesAndSpeedsCleanly() {
        assertEquals("512 B", TimeFormatter.formatBytes(512L));
        assertEquals("2.0 KB", TimeFormatter.formatBytes(2048L));
        assertEquals("1.00 MB", TimeFormatter.formatBytes(1024L * 1024L));
        assertEquals("1.0 KB/s", TimeFormatter.formatSpeed(1024L));
    }
}
