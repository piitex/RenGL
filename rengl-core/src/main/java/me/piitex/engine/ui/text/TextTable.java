package me.piitex.engine.ui.text;

import me.piitex.engine.ui.color.Paint;
import me.piitex.engine.utils.flags.GeneratedClass;

import java.util.List;

/**
 * The cells of a table block (see {@link FormattedBlock#table()}): a header row and any number of rows under it, all
 * with as many cells as the header. {@link me.piitex.engine.ui.overlays.FormattedTextOverlay} draws it as a grid, with
 * the header bold and each column as wide as its text needs, wrapping inside the cells when the table would not fit.
 *
 * @param header           the cells of the header row
 * @param rows             the rows under the header
 * @param alignments       how each column's text sits in its cells, one per header cell
 * @param borderColor      the color of the lines round the cells, or null for none
 * @param headerBackground a fill drawn behind the header row, or null for none
 */
@GeneratedClass(prompter = "piitex", model = "Claude Sonnet 5.5", reviewed = false)
public record TextTable(List<Cell> header, List<List<Cell>> rows, List<TextAlign> alignments,
                        Paint borderColor, Paint headerBackground) {
    /**
     * One cell: its plain text, and the inline emphasis, code and links within it.
     */
    public record Cell(String text, List<InlineRun> runs) {
        public Cell {
            text = text == null ? "" : text;
            runs = runs == null ? List.of() : List.copyOf(runs);
        }
    }

    public TextTable {
        header = List.copyOf(header);
        rows = rows.stream().map(List::copyOf).toList();
        alignments = List.copyOf(alignments);
        if (header.isEmpty()) throw new IllegalArgumentException("A table needs at least one column");
        int columns = header.size();
        if (alignments.size() != columns || rows.stream().anyMatch(row -> row.size() != columns)) {
            throw new IllegalArgumentException("Every row and the alignments need " + columns + " entries, as the header has");
        }
    }

    public int columns() {
        return header.size();
    }
}
