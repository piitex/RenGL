package me.piitex.engine.installer;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SetupProcessTest {
    @Test
    void withNothingSaidAFirstInstallIsOffered() {
        var offer = SetupProcess.Offer.read(java.util.Map.of(), "C:\\Users\\me\\App", "C:\\Program Files\\App");
        assertEquals(new SetupProcess.Choices("C:\\Users\\me\\App", true, true, false), offer.first());
        assertEquals(new SetupProcess.Choices("C:\\Program Files\\App", true, true, true), offer.of(true));
    }

    @Test
    void startsWithTheChoicesOfTheInstallTheSetupProgramFound() {
        var offer = SetupProcess.Offer.read(java.util.Map.of("dir", "C:\\Users\\me\\App", "desktop", "1", "startmenu", "1",
                "all-dir", "D:\\Apps\\App", "all-desktop", "0", "all-startmenu", "1", "all-users", "1"), "x", "y");
        assertEquals(new SetupProcess.Choices("D:\\Apps\\App", false, true, true), offer.first());
        assertEquals(new SetupProcess.Choices("C:\\Users\\me\\App", true, true, false), offer.of(false));
    }

    @Test
    void readsProgressLines() {
        assertEquals(new SetupProcess.Progress(42), SetupProcess.parse("progress=42"));
        assertEquals(new SetupProcess.Progress(100), SetupProcess.parse("progress=100 "));
    }

    @Test
    void keepsProgressInRange() {
        assertEquals(new SetupProcess.Progress(100), SetupProcess.parse("progress=250"));
        assertEquals(new SetupProcess.Progress(0), SetupProcess.parse("progress=-3"));
    }

    @Test
    void readsFailures() {
        assertEquals(new SetupProcess.Failure("Could not create the folder: C:\\x"), SetupProcess.parse("error=Could not create the folder: C:\\x"));
    }

    @Test
    void ignoresOtherLines() {
        assertNull(SetupProcess.parse(""));
        assertNull(SetupProcess.parse("progress=abc"));
        assertNull(SetupProcess.parse("something else"));
    }

    @Test
    void aPretendInstallFailsHalfwayWithTheGivenReason() throws InterruptedException {
        java.util.List<Integer> seen = new java.util.ArrayList<>();
        assertEquals("disk full", SetupProcess.simulate(seen::add, "disk full"));
        assertEquals(50, seen.size());
        assertEquals(49, seen.getLast());
    }

    @Test
    void aPretendInstallWithoutAReasonFinishes() throws InterruptedException {
        java.util.List<Integer> seen = new java.util.ArrayList<>();
        assertNull(SetupProcess.simulate(seen::add, null));
        assertEquals(100, seen.getLast());
    }

    @Test
    void commandCarriesTheChoices() {
        var command = SetupProcess.command(Path.of("C:\\Temp\\setup.exe"), new SetupProcess.Choices("C:\\Apps\\My App", true, false, false));
        assertEquals(java.util.List.of("C:\\Temp\\setup.exe", "/S", "/DIR=C:\\Apps\\My App", "/DESKTOP=1", "/STARTMENU=0", "/PROGRESS"), command);
    }

    @Test
    void commandAsksForAllUsersOnlyWhenChosen() {
        var command = SetupProcess.command(Path.of("C:\\Temp\\setup.exe"), new SetupProcess.Choices("C:\\Program Files\\My App", true, true, true));
        assertEquals(java.util.List.of("C:\\Temp\\setup.exe", "/S", "/DIR=C:\\Program Files\\My App", "/DESKTOP=1", "/STARTMENU=1", "/PROGRESS", "/ALLUSERS=1"), command);
    }
}
