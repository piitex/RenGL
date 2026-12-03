package me.piitex.engine.ui.text;

import me.piitex.engine.utils.flags.GeneratedClass;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@GeneratedClass(prompter = "piitex", model = "Claude Sonnet 5.5", reviewed = false)
class MarkdownFormatPresetTest {
    private final MarkdownFormatPreset preset = new MarkdownFormatPreset();

    private List<FormattedBlock> parse(String source) {
        return preset.parse(source);
    }

    @Test
    void headingsAndParagraphsAreAsTheyWere() {
        List<FormattedBlock> blocks = parse("# Title\n\nFirst line\nsecond line\n\n#tag is not a heading");
        assertEquals(3, blocks.size());
        assertEquals("Title", blocks.get(0).text());
        assertTrue(blocks.get(0).style().bold());
        assertEquals("First line second line", blocks.get(1).text());
        assertEquals("#tag is not a heading", blocks.get(2).text());
        assertEquals("", blocks.get(1).marker());
        assertNull(blocks.get(1).background());
    }

    @Test
    void bulletsAndNumbersBecomeItemsWithMarkers() {
        List<FormattedBlock> blocks = parse("Intro\n\n- one\n* two\n  carries on\n\n1. first\n2. second");
        assertEquals(5, blocks.size());
        assertEquals("•", blocks.get(1).marker());
        assertEquals("one", blocks.get(1).text());
        assertEquals("two carries on", blocks.get(2).text());
        assertEquals("1.", blocks.get(3).marker());
        assertEquals("2.", blocks.get(4).marker());
        assertTrue(blocks.get(1).indent() > 0, "an item is in from the left");
        assertTrue(blocks.get(2).spacingBefore() < blocks.get(1).spacingBefore(), "items sit closer than a list from its paragraph");
    }

    @Test
    void anItemTwoSpacesInSitsOneLevelDeeper() {
        List<FormattedBlock> blocks = parse("- top\n  - inside");
        assertEquals(2, blocks.size());
        assertTrue(blocks.get(1).indent() > blocks.get(0).indent());
    }

    @Test
    void fencedCodeKeepsItsLinesAndGetsABackground() {
        List<FormattedBlock> blocks = parse("Before\n\n```json\n{\n  \"a\": 1\n}\n```\n\nAfter");
        assertEquals(3, blocks.size());
        FormattedBlock code = blocks.get(1);
        assertEquals("{\n  \"a\": 1\n}", code.text());
        assertNotNull(code.background());
        assertEquals("After", blocks.get(2).text());
    }

    @Test
    void headingsAndListsInsideCodeAreLeftAlone() {
        List<FormattedBlock> blocks = parse("```\n# not a heading\n- not an item\n```");
        assertEquals(1, blocks.size());
        assertEquals("# not a heading\n- not an item", blocks.getFirst().text());
    }

    @Test
    void aFenceThatIsNeverClosedRunsToTheEnd() {
        List<FormattedBlock> blocks = parse("```\nline");
        assertEquals(1, blocks.size());
        assertEquals("line", blocks.getFirst().text());
    }

    @Test
    void inlineMarksAreTakenOutAndWhatTheyWrapIsKept() {
        assertEquals("a bold word", MarkdownFormatPreset.inline("a **bold** word"));
        assertEquals("an italic word", MarkdownFormatPreset.inline("an *italic* word"));
        assertEquals("set size to 12", MarkdownFormatPreset.inline("set `size` to 12"));
        assertEquals("see the guide", MarkdownFormatPreset.inline("see [the guide](https://example.com/x)"));
        assertEquals("2 * 3 * 4", MarkdownFormatPreset.inline("2 * 3 * 4"), "spaced asterisks are not emphasis");
        assertEquals("snake_case_name", MarkdownFormatPreset.inline("snake_case_name"));
    }

    @Test
    void aRuleEndsTheParagraphAndDrawsNothing() {
        List<FormattedBlock> blocks = parse("above\n---\nbelow");
        assertEquals(2, blocks.size());
    }

    @Test
    void aTableBecomesOneBlockOfCells() {
        List<FormattedBlock> blocks = parse("""
                Before
                | System | File |
                |---|---|
                | Windows (x64) | `setup.exe` |
                | Linux x64 | `a.deb` / `a.rpm` |

                After""");
        assertEquals(3, blocks.size());
        TextTable table = blocks.get(1).table();
        assertEquals(List.of("System", "File"), table.header().stream().map(TextTable.Cell::text).toList());
        assertEquals(2, table.rows().size());
        assertEquals("a.deb / a.rpm", table.rows().get(1).get(1).text());
        assertEquals(2, table.rows().get(1).get(1).runs().size());
        assertTrue(table.rows().get(1).get(1).runs().getFirst().code());
        assertEquals("System | File\nWindows (x64) | setup.exe\nLinux x64 | a.deb / a.rpm", blocks.get(1).text());
        assertEquals("After", blocks.get(2).text());
        assertNull(blocks.get(0).table());
    }

    @Test
    void theColonsAlignTheColumnsAndTheOuterPipesAreOptional() {
        TextTable table = parse("a | b | c | d\n:-- | :-: | --: | -\n1 | 2 | 3 | 4").getFirst().table();
        assertEquals(List.of(TextAlign.LEFT, TextAlign.CENTER, TextAlign.RIGHT, TextAlign.LEFT), table.alignments());
        assertEquals("4", table.rows().getFirst().get(3).text());
    }

    @Test
    void rowsAreCutOrFilledToTheHeadersWidth() {
        TextTable table = parse("| a | b |\n|---|---|\n| 1 |\n| 1 | 2 | 3 |\n||x|").getFirst().table();
        assertEquals(List.of("1", ""), table.rows().get(0).stream().map(TextTable.Cell::text).toList());
        assertEquals(List.of("1", "2"), table.rows().get(1).stream().map(TextTable.Cell::text).toList());
        assertEquals(List.of("", "x"), table.rows().get(2).stream().map(TextTable.Cell::text).toList());
    }

    @Test
    void anEscapedPipeStaysInItsCell() {
        TextTable table = parse("| a \\| b | `x\\|y` | \\*z\\* |\n|-|-|-|").getFirst().table();
        assertEquals(List.of("a | b", "x|y", "*z*"), table.header().stream().map(TextTable.Cell::text).toList());
        assertTrue(table.rows().isEmpty());
    }

    @Test
    void aTableEndsAtALineWithoutAPipeOrAnotherBlock() {
        List<FormattedBlock> blocks = parse("|a|\n|-|\n|1|\ntext\n\n|a|\n|-|\n- item | x\n\n|a|\n|-|\n# Title | y");
        assertEquals(6, blocks.size());
        assertEquals("text", blocks.get(1).text());
        assertEquals("•", blocks.get(3).marker());
        assertEquals("Title | y", blocks.get(5).text());
    }

    @Test
    void pipesWithoutTheLineOfDashesAreAParagraph() {
        assertNull(parse("| a | b |\n| 1 | 2 |").getFirst().table());
        assertNull(parse("| a | b |\n|---|").getFirst().table(), "not as many columns");
        assertNull(parse("a | b\n---").getFirst().table(), "that is a rule");
        assertNull(parse("```\n|a|\n|-|\n```").getFirst().table(), "code is left alone");
    }

    @Test
    void nothingGivesNothing() {
        assertTrue(parse("").isEmpty());
        assertTrue(parse(null).isEmpty());
        assertTrue(parse("```\n```").isEmpty());
    }

    @Test
    void aListItemStartingWithBracketsIsATask() {
        String source = "- [ ] write **it**\r\n* [x] test it\n  + [X] twice\n2. [ ] ship it\n- [x]";
        List<FormattedBlock> blocks = new MarkdownFormatPreset().parse(source);
        assertEquals(List.of("write it", "test it", "twice", "ship it", ""), blocks.stream().map(FormattedBlock::text).toList());
        assertEquals(List.of(false, true, true, false, true), blocks.stream().map(b -> b.task().checked()).toList());
        assertEquals(List.of("", "", "", "2.", ""), blocks.stream().map(FormattedBlock::marker).toList(), "the box stands for a bullet");
        assertTrue(blocks.get(2).indent() > blocks.get(1).indent());
        assertEquals(1, blocks.getFirst().runs().size());
        for (FormattedBlock block : blocks) {
            int at = block.task().sourceIndex();
            assertEquals('[', source.charAt(at - 1));
            assertEquals(']', source.charAt(at + 1));
            assertEquals(block.task().checked(), source.charAt(at) != ' ');
        }
    }

    @Test
    void bracketsThatAreNotATaskStayAsTheyAre() {
        List<FormattedBlock> blocks = new MarkdownFormatPreset().parse("- [x](https://example.com)\n- [y] no\n- [ ]no\n\n[ ] not in a list");
        assertTrue(blocks.stream().allMatch(b -> b.task() == null));
        assertEquals(List.of("x", "[y] no", "[ ]no", "[ ] not in a list"), blocks.stream().map(FormattedBlock::text).toList());
    }
}
