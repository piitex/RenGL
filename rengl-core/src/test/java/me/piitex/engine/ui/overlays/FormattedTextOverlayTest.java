package me.piitex.engine.ui.overlays;

import org.lwjgl.glfw.GLFW;
import me.piitex.engine.ui.scroll.ScrollContainer;
import me.piitex.engine.input.InputProcessor;
import me.piitex.engine.WindowOptions;
import me.piitex.engine.Window;
import me.piitex.engine.ui.Element;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.text.BracketFormatPreset;
import me.piitex.engine.ui.text.MarkdownFormatPreset;
import me.piitex.engine.ui.text.TextStyle;
import me.piitex.engine.ui.theme.DarkTheme;
import me.piitex.engine.ui.theme.ThemeManager;
import me.piitex.engine.utils.flags.GeneratedClass;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@GeneratedClass(prompter = "piitex", model = "Claude Sonnet 5.5", reviewed = false)
class FormattedTextOverlayTest {
    private static final Color RED = new Color(1f, 0f, 0f, 1f);

    @AfterEach
    void putTheThemeBack() {
        ThemeManager.setCurrent(null);
    }

    private static <T extends Element> List<T> of(FormattedTextOverlay overlay, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Element element : overlay.getElements().values()) if (type.isInstance(element)) found.add(type.cast(element));
        found.sort((a, b) -> Double.compare(a.getY(), b.getY()));
        return found;
    }

    private static FormattedTextOverlay make(String source) {
        MarkdownFormatPreset preset = new MarkdownFormatPreset();
        preset.setBodyStyle(new TextStyle(14f, false, false, RED));
        FormattedTextOverlay overlay = new FormattedTextOverlay(400, 300, preset);
        overlay.setSource(source);
        return overlay;
    }

    @Test
    void aStylesColorHoldsEvenWhenTheThemeIsAnother() {
        ThemeManager.setCurrent(new DarkTheme());
        FormattedTextOverlay overlay = make("Some text.");
        TextFlowOverlay text = of(overlay, TextFlowOverlay.class).getFirst();
        assertEquals(RED.getR(), ((Color) text.getTextColor()).getR());
        assertEquals(0f, ((Color) text.getTextColor()).getG());
        text.applyTheme(new DarkTheme());
        assertEquals(0f, ((Color) text.getTextColor()).getG(), "a theme applied later doesn't take it back");
    }

    @Test
    void aListItemHasItsMarkerBesideItsText() {
        FormattedTextOverlay overlay = make("- first\n- second");
        List<TextFlowOverlay> items = of(overlay, TextFlowOverlay.class);
        assertEquals(2, items.size());
        List<TextOverlay> markers = of(overlay, TextOverlay.class).stream().filter(t -> !(t instanceof TextFlowOverlay)).toList();
        assertEquals(2, markers.size());
        assertEquals("•", markers.getFirst().getText());
        assertTrue(items.getFirst().getX() > markers.getFirst().getX() + markers.getFirst().getWidth() - 1, "the text starts after the marker");
        assertTrue(items.getFirst().getWidth() < 400, "and is narrower for it");
        assertTrue(items.get(1).getY() > items.getFirst().getY());
    }

    @Test
    void aCodeBlockIsDrawnOnABackgroundWithPadding() {
        FormattedTextOverlay overlay = make("```\nline one\nline two\n```");
        TextFlowOverlay code = of(overlay, TextFlowOverlay.class).getFirst();
        assertNotNull(code.getStyling().getBackgroundColor());
        assertEquals(8f, code.getPadding());
        assertTrue(code.getHeight() > 2 * 12, "two lines and the padding");
    }

    @Test
    void buildingAgainTakesTheOldBlocksAway() {
        FormattedTextOverlay overlay = make("- a\n- b\n\nparagraph");
        int first = overlay.getElements().size();
        overlay.setSource("- a\n- b\n\nparagraph");
        assertEquals(first, overlay.getElements().size(), "markers go with their blocks");
        overlay.setSource("");
        assertTrue(of(overlay, TextFlowOverlay.class).isEmpty());
        assertTrue(of(overlay, TextOverlay.class).isEmpty());
    }

    @Test
    void changingTheWidthWrapsAgainWithoutParsing() {
        int[] parses = {0};
        MarkdownFormatPreset real = new MarkdownFormatPreset();
        FormattedTextOverlay overlay = new FormattedTextOverlay(400, 300, source -> {
            parses[0]++;
            return real.parse(source);
        });
        overlay.setSource("word ".repeat(80));
        assertEquals(1, parses[0]);
        TextFlowOverlay text = of(overlay, TextFlowOverlay.class).getFirst();
        double wide = text.getHeight();
        overlay.setWidth(120);
        assertEquals(1, parses[0], "no second parse");
        assertSame(text, of(overlay, TextFlowOverlay.class).getFirst(), "the same block, wrapped again");
        assertTrue(text.getHeight() > wide, "narrower is taller");
        overlay.setWidth(400);
        assertEquals(wide, text.getHeight(), 0.5);
    }

    @Test
    void thePresetCanBeSwitchedAfterwards() {
        FormattedTextOverlay overlay = make("# Title\n\ntext");
        assertEquals("Title", of(overlay, TextFlowOverlay.class).getFirst().getText());
        BracketFormatPreset bracket = new BracketFormatPreset();
        overlay.setPreset(bracket);
        assertSame(bracket, overlay.getPreset());
        assertEquals("# Title", of(overlay, TextFlowOverlay.class).getFirst().getText(), "the same source, read the new way");
        assertThrows(NullPointerException.class, () -> overlay.setPreset(null));
    }

    @Test
    void inlineMarksReachTheBlocksAsRuns() {
        FormattedTextOverlay overlay = make("a **bold** [link](https://example.com) word");
        TextFlowOverlay text = of(overlay, TextFlowOverlay.class).getFirst();
        assertEquals("a bold link word", text.getText());
        assertEquals(2, text.getRuns().size());
    }

    @Test
    void aClickOnALinkOpensItsAddressAndOneElsewhereDoesNot() {
        FormattedTextOverlay overlay = make("go [here](https://example.com/a) now");
        List<String> opened = new ArrayList<>();
        overlay.setLinkHandler(opened::add);
        TextFlowOverlay text = of(overlay, TextFlowOverlay.class).getFirst();
        double here = text.getOrBuildFont().measureTextWidth("go ") + text.getX();
        assertEquals("https://example.com/a", text.hrefAt(here + 3, text.getY() + 3));
        assertNull(text.hrefAt(text.getX() + 1, text.getY() + 3), "'go' is not part of it");
        assertNull(text.hrefAt(here + 3, text.getY() + 300), "nor is below the text");
    }

    private static final String TABLE = """
            | System | File |
            |---|--:|
            | Windows (x64) | `cca-1.1-windows-x64-setup.exe` |
            | Linux arm64 | [`cca-1.1-linux-arm64.deb`](https://example.com/deb) / `cca-1.1-linux-arm64.rpm` |

            after""";

    @Test
    void aTableIsAGridOfCellsLinedUpInRowsAndColumns() {
        FormattedTextOverlay overlay = new FormattedTextOverlay(700, 300, new MarkdownFormatPreset());
        overlay.setSource(TABLE);
        TextTableGrid grid = of(overlay, TextTableGrid.class).getFirst();
        List<TextFlowOverlay> cells = grid.cells();
        assertEquals(6, cells.size());
        assertTrue(cells.get(0).isBold(), "the header is bold");
        assertFalse(cells.get(2).isBold());
        assertEquals(cells.get(0).getX(), cells.get(4).getX(), "a column shares its left edge");
        assertEquals(cells.get(1).getWidth(), cells.get(5).getWidth());
        assertEquals(cells.get(0).getX() + cells.get(0).getWidth(), cells.get(1).getX(), 0.01);
        assertEquals(cells.get(2).getY(), cells.get(3).getY(), "and a row its top");
        assertTrue(cells.get(4).getY() > cells.get(2).getY() + cells.get(2).getHeight() - 1);
        assertTrue(grid.getWidth() < 700, "no wider than its text needs");
        assertEquals(cells.get(2).getHeight(), cells.get(0).getHeight(), 1, "nothing wraps with room to spare");
        TextFlowOverlay after = of(overlay, TextFlowOverlay.class).getLast();
        assertEquals("after", after.getText());
        assertTrue(after.getY() >= grid.getY() + grid.getHeight(), "the next block is under the table");
    }

    @Test
    void aTableTooWideForThePageWrapsInsideItsCells() {
        FormattedTextOverlay overlay = new FormattedTextOverlay(700, 300, new MarkdownFormatPreset());
        overlay.setSource(TABLE);
        TextTableGrid grid = of(overlay, TextTableGrid.class).getFirst();
        double height = grid.getHeight(), width = grid.getWidth();
        for (double narrow : new double[]{360, 150, 40}) {
            overlay.setWidth(narrow);
            assertTrue(grid.getWidth() <= narrow, "fits " + narrow);
            assertTrue(grid.getHeight() > height, "by getting taller");
            for (TextFlowOverlay cell : grid.cells()) assertTrue(cell.getX() + cell.getWidth() <= narrow);
        }
        overlay.setWidth(700);
        assertEquals(width, grid.getWidth(), 0.01);
        assertEquals(height, grid.getHeight(), 0.01);
    }

    @Test
    void linksInATableOpenAndBuildingAgainTakesTheTableAway() {
        FormattedTextOverlay overlay = new FormattedTextOverlay(700, 300, new MarkdownFormatPreset());
        List<String> opened = new ArrayList<>();
        overlay.setLinkHandler(opened::add);
        overlay.setSource(TABLE);
        TextFlowOverlay linked = of(overlay, TextTableGrid.class).getFirst().cells().get(5);
        assertNotNull(linked.getMouseClickListenerConsumer());
        assertEquals("https://example.com/deb", linked.hrefAt(linked.getX() + linked.getPadding() + 3, linked.getY() + linked.getPadding() + 3));
        int first = overlay.getElements().size();
        overlay.setSource(TABLE);
        assertEquals(first, overlay.getElements().size());
        overlay.setSource("");
        assertTrue(overlay.getElements().values().stream().noneMatch(e -> e instanceof TextOverlay || e instanceof TextTableGrid));
    }

    @Test
    void linksTurnedOffStayOffWhenTheBlocksAreBuiltAgain() {
        String source = "[a](https://example.com/a)\n\n| [b](https://example.com/b) |\n|---|";
        FormattedTextOverlay overlay = make(source);
        overlay.setLinkHandler(null);
        var off = of(overlay, TextFlowOverlay.class).getFirst().linkHandler();
        overlay.setSource(source);
        List<TextFlowOverlay> rebuilt = of(overlay, TextFlowOverlay.class);
        assertEquals(2, rebuilt.size());
        for (TextFlowOverlay flow : rebuilt) assertSame(off, flow.linkHandler(), "not back to the browser");
    }

    @Test
    void aBlockWithNoLinkDoesNotTakeClicks() {
        FormattedTextOverlay overlay = make("a **bold** word");
        assertNull(of(overlay, TextFlowOverlay.class).getFirst().getMouseClickListenerConsumer());
    }

    private static final String TASKS = "# List\r\n\r\n- [ ] first\r\n- [x] second\r\n- plain";

    @Test
    void aTaskHasABoxInFrontOfItsText() {
        FormattedTextOverlay overlay = make(TASKS);
        List<CheckBoxOverlay> boxes = of(overlay, CheckBoxOverlay.class);
        assertEquals(2, boxes.size());
        assertFalse(boxes.getFirst().isChecked());
        assertTrue(boxes.get(1).isChecked());
        assertEquals("first", boxes.getFirst().getAccessibleName());
        TextFlowOverlay first = of(overlay, TextFlowOverlay.class).get(1);
        assertTrue(first.getX() >= boxes.getFirst().getX() + boxes.getFirst().getWidth());
        assertTrue(boxes.getFirst().getY() >= first.getY());
        assertTrue(boxes.getFirst().getY() + boxes.getFirst().getHeight() <= first.getY() + first.getHeight() + 1, "level with its line");
        overlay.setSource(TASKS);
        assertEquals(2, of(overlay, CheckBoxOverlay.class).size(), "boxes go with their blocks");
    }

    @Test
    void tickingABoxWritesItIntoTheSource() {
        FormattedTextOverlay overlay = make(TASKS);
        List<FormattedTextOverlay.TaskToggle> seen = new ArrayList<>();
        List<String> saved = new ArrayList<>();
        overlay.onTaskToggle(change -> {
            seen.add(change);
            saved.add(overlay.getSource());
        });
        List<CheckBoxOverlay> boxes = of(overlay, CheckBoxOverlay.class);
        boxes.getFirst().activate();
        boxes.get(1).activate();
        assertEquals(List.of(new FormattedTextOverlay.TaskToggle(0, "first", true),
                new FormattedTextOverlay.TaskToggle(1, "second", false)), seen);
        assertEquals(TASKS.replace("[ ] first", "[x] first"), saved.getFirst(), "already written when the listener runs");
        assertEquals("# List\r\n\r\n- [x] first\r\n- [ ] second\r\n- plain", overlay.getSource());
        overlay.setPreset(new MarkdownFormatPreset());
        assertEquals(List.of(true, false), of(overlay, CheckBoxOverlay.class).stream().map(CheckBoxOverlay::isChecked).toList());
    }

    @Test
    void tasksCanBeShownWithoutBeingClickable() {
        FormattedTextOverlay overlay = make(TASKS);
        overlay.setTasksEditable(false);
        assertTrue(of(overlay, CheckBoxOverlay.class).stream().allMatch(CheckBoxOverlay::isDisabled));
        overlay.setSource(TASKS);
        assertTrue(of(overlay, CheckBoxOverlay.class).stream().allMatch(CheckBoxOverlay::isDisabled), "nor those built later");
        overlay.setTasksEditable(true);
        assertTrue(of(overlay, CheckBoxOverlay.class).stream().noneMatch(CheckBoxOverlay::isDisabled));
    }

    @Test
    void aMouseClickOnABoxTicksItEvenWhenScrolled() {
        Window window = new Window(new WindowOptions("test").setDimensions(400, 200));
        InputProcessor processor = new InputProcessor();
        FormattedTextOverlay overlay = new FormattedTextOverlay(300, 100, new MarkdownFormatPreset());
        overlay.setSource("filler\n\n".repeat(8) + "- [ ] at the end");
        ScrollContainer page = new ScrollContainer(0, 0, 400, 200);
        page.addElement(overlay);
        window.addContainer(page);
        overlay.scrollTo(0, 10_000);
        CheckBoxOverlay box = of(overlay, CheckBoxOverlay.class).getFirst();
        window.getInputManager().onCursorPos(0, box.getAbsoluteX() + 5, box.getAbsoluteY() + 5);
        window.getInputManager().onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 0);
        processor.processEvents(window);
        window.getInputManager().onMouseButton(0, GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_RELEASE, 0);
        processor.processEvents(window);
        assertTrue(box.isChecked());
        assertTrue(overlay.getSource().endsWith("- [x] at the end"));
        assertTrue(overlay.getScrollOffsetY() > 0, "and the page stays where it was");
    }
}
