package me.piitex.engine.gl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FullscreenMonitorTest {
    @Test
    void aWindowInsideAMonitorOverlapsItByItsWholeArea() {
        assertEquals(800L * 600, GLFWindow.overlap(100, 100, 800, 600, 0, 0, 1920, 1080));
    }

    @Test
    void aWindowAcrossTwoMonitorsOverlapsEachByItsShareOfThem() {
        // 1000 wide, from x 1420: 500 on the left monitor and 500 on the right one; the right one is taller.
        assertEquals(500L * 600, GLFWindow.overlap(1420, 100, 1000, 600, 0, 0, 1920, 1080));
        assertEquals(500L * 600, GLFWindow.overlap(1420, 100, 1000, 600, 1920, -200, 2560, 1440));
        // Shifted right, the right monitor has more.
        assertEquals(400L * 600, GLFWindow.overlap(1520, 100, 1000, 600, 0, 0, 1920, 1080));
        assertEquals(600L * 600, GLFWindow.overlap(1520, 100, 1000, 600, 1920, -200, 2560, 1440));
    }

    @Test
    void aWindowOffEveryMonitorOverlapsNone() {
        // Where Windows parks a minimized window.
        assertEquals(0L, GLFWindow.overlap(-32000, -32000, 160, 28, 0, 0, 1920, 1080));
        // Touching edges share no area.
        assertEquals(0L, GLFWindow.overlap(1920, 0, 800, 600, 0, 0, 1920, 1080));
    }
}
