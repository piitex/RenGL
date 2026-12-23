package me.piitex.engine.video;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** A video opened from memory must come out exactly like the same one opened from disk. */
class MemoryVideoTest {
    @TempDir
    File dir;

    @Test
    void systemDecoderReadsTheSameFromMemory() throws Exception {
        Assumptions.assumeTrue(WinMediaSource.available(), "only Windows decodes from memory");
        for (String name : new String[]{"h264-aac-640x360.mp4", "h264-rotated-640x360.mp4", "h264-quadrants-320x180.mp4"}) {
            File file = SystemMediaSourceTest.fixture(name);
            try (Demuxer disk = MediaFiles.open(file); Demuxer memory = MediaFiles.open(Files.readAllBytes(file.toPath()), name)) {
                assertTrue(memory.info().container().startsWith("OS"));
                assertSame(disk, memory);
                disk.seek(0.5);
                memory.seek(0.5);
                assertSame(disk, memory);
            }
        }
    }

    @Test
    void ownReadersReadTheSameFromMemory() throws Exception {
        File file = new AviBuilder(64, 48, 10, false).frames(8).tone(0.8).write(dir, "own.avi");
        try (Demuxer disk = MediaFiles.open(file); Demuxer memory = MediaFiles.open(Files.readAllBytes(file.toPath()), "own.avi")) {
            assertSame(disk, memory);
        }
    }

    @Test
    void readsInPlaceAndStopsAtTheEnd() throws Exception {
        byte[] data = new byte[200_000]; // more than the window of a file on disk
        new Random(1).nextBytes(data);
        try (ByteSource source = new ByteSource(data)) {
            assertArrayEquals(data, source.bytes(data.length));
            assertThrows(java.io.EOFException.class, source::u8);
            source.seek(199_999);
            assertEquals(data[199_999] & 0xFF, source.u8());
        }
    }

    @Test
    void saysWhatItCannotRead() {
        assertThrows(UnsupportedOperationException.class, () -> VideoPlayer.open(new byte[100], "junk.bin"));
        assertThrows(UnsupportedOperationException.class, () -> VideoPlayer.open(new byte[0], "empty.mp4"));
    }

    private static void assertSame(Demuxer disk, Demuxer memory) throws Exception {
        assertEquals(disk.info(), memory.info());
        FrameDecoder diskVideo = disk.videoDecoder(), memoryVideo = memory.videoDecoder();
        Packet a;
        int pictures = 0;
        while ((a = disk.next()) != null) {
            Packet b = memory.next();
            assertNotNull(b);
            assertEquals(a.stream(), b.stream());
            if (a.stream() != disk.videoStream()) continue;
            VideoFrame x = diskVideo.decode(a), y = memoryVideo.decode(b);
            assertEquals(x.pts(), y.pts());
            assertArrayEquals(x.pixels(), y.pixels());
            pictures++;
        }
        assertNull(memory.next());
        assertTrue(pictures > 0);
    }
}
