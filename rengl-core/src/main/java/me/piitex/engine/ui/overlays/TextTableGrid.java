package me.piitex.engine.ui.overlays;

import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.ui.color.AnimatedPaint;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.color.Paint;
import me.piitex.engine.ui.text.TextStyle;
import me.piitex.engine.ui.text.TextTable;
import me.piitex.engine.utils.flags.GeneratedClass;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * A {@link TextTable} as {@link FormattedTextOverlay} draws it: this element is the header's fill and the lines, and
 * the cells are {@link TextFlowOverlay}s which the overlay adds on top of it, so they wrap and take link clicks as any
 * other block does.
 */
@GeneratedClass(prompter = "piitex", model = "Claude Sonnet 5.5", reviewed = false)
final class TextTableGrid extends Overlay {
    private static final float PADDING = 6f;
    private static final float LINE = 1f;

    private final TextTable table;
    private final float fontSize;
    private final List<List<TextFlowOverlay>> cells = new ArrayList<>(); // by row, the header first
    private double[] columnEdges = new double[0]; // from this element's left
    private double[] rowEdges = new double[0];    // from this element's top

    TextTableGrid(TextTable table, TextStyle style) {
        this.table = table;
        this.fontSize = style.fontSize();
        getStyling().applyThemeBackgroundColor(Color.TRANSPARENT);
        getStyling().applyThemeHoverColor(Color.TRANSPARENT);
        getStyling().applyThemeBorderThickness(0f);

        Paint color = style.color() != null ? style.color() : Color.BLACK;
        List<List<TextTable.Cell>> rows = new ArrayList<>();
        rows.add(table.header());
        rows.addAll(table.rows());
        for (List<TextTable.Cell> row : rows) {
            List<TextFlowOverlay> built = new ArrayList<>();
            for (int column = 0; column < row.size(); column++) {
                TextTable.Cell cell = row.get(column);
                TextFlowOverlay flow = new TextFlowOverlay(cell.text(), 1, style.fontSize(), color);
                flow.setBold(style.bold() || cells.isEmpty());
                flow.setItalic(style.italic());
                if (style.color() != null) flow.setTextColor(style.color()); // set on purpose, so a theme doesn't take it back
                flow.setTextAlign(table.alignments().get(column));
                flow.setPadding(PADDING);
                if (!cell.runs().isEmpty()) flow.setRuns(cell.runs());
                built.add(flow);
            }
            cells.add(built);
        }
    }

    /** Every cell, row by row. */
    List<TextFlowOverlay> cells() {
        return cells.stream().flatMap(List::stream).toList();
    }

    /**
     * Places the grid and its cells with the top left corner at {@code (left, top)}, no wider than {@code available}.
     *
     * @return the height of the table
     */
    double layout(double left, double top, double available) {
        double[] widths = columnWidths(Math.max(1, available - LINE));

        columnEdges = new double[widths.length + 1];
        for (int column = 0; column < widths.length; column++) columnEdges[column + 1] = columnEdges[column] + widths[column];

        rowEdges = new double[cells.size() + 1];
        for (int r = 0; r < cells.size(); r++) {
            List<TextFlowOverlay> row = cells.get(r);
            double height = fontSize * 1.3 + 2 * PADDING; // a row of empty cells still has a line's height
            for (int column = 0; column < row.size(); column++) {
                row.get(column).setWidth(widths[column]);
                height = Math.max(height, row.get(column).getHeight());
            }
            height = Math.ceil(height);
            for (int column = 0; column < row.size(); column++) {
                TextFlowOverlay cell = row.get(column);
                cell.setPosition(left + columnEdges[column], top + rowEdges[r] + Math.floor((height - cell.getHeight()) / 2));
            }
            rowEdges[r + 1] = rowEdges[r] + height;
        }

        setPosition(left, top);
        setWidth(columnEdges[widths.length] + LINE);
        setHeight(rowEdges[cells.size()] + LINE);
        return getHeight();
    }

    /**
     * Each column as wide as its longest text, when that fits. Otherwise the columns keep room for their widest word and
     * share what is left by how much more they want; when even the words don't fit, the narrow columns keep theirs and
     * the wide ones split the rest, breaking words.
     */
    private double[] columnWidths(double available) {
        int columns = table.columns();
        double[] wanted = new double[columns];
        double[] least = new double[columns];
        for (List<TextFlowOverlay> row : cells) {
            for (int column = 0; column < columns; column++) {
                TextFlowOverlay cell = row.get(column);
                wanted[column] = Math.max(wanted[column], Math.ceil(cell.unwrappedWidth()) + 2 * PADDING + 1);
                least[column] = Math.max(least[column], Math.ceil(cell.widestWordWidth()) + 2 * PADDING + 1);
            }
        }
        double wantedSum = Arrays.stream(wanted).sum();
        if (wantedSum <= available) return wanted;

        double[] widths = new double[columns];
        double leastSum = Arrays.stream(least).sum();
        if (leastSum <= available) {
            double share = (available - leastSum) / (wantedSum - leastSum);
            for (int column = 0; column < columns; column++) widths[column] = Math.floor(least[column] + (wanted[column] - least[column]) * share);
            return widths;
        }
        int[] narrowestFirst = IntStream.range(0, columns).boxed().sorted(Comparator.comparingDouble(c -> least[c])).mapToInt(Integer::intValue).toArray();
        double left = available;
        for (int i = 0; i < columns; i++) {
            int column = narrowestFirst[i];
            widths[column] = Math.max(1, Math.floor(Math.min(least[column], left / (columns - i))));
            left -= widths[column];
        }
        return widths;
    }

    @Override
    public void update(float delta) {
        super.update(delta);
        AnimatedPaint.advanceIfAnimated(table.headerBackground(), delta);
        AnimatedPaint.advanceIfAnimated(table.borderColor(), delta);
    }

    @Override
    public void render(Renderer renderer) {
        if (!isEnabled() || rowEdges.length < 2) return;
        super.render(renderer);

        float x = (float) getX(), y = (float) getY();
        float width = (float) columnEdges[columnEdges.length - 1] + LINE, height = (float) rowEdges[rowEdges.length - 1] + LINE;
        Paint fill = table.headerBackground();
        if (fill != null) renderer.drawQuad(x, y, width, (float) rowEdges[1], fill, 0f);

        Paint line = table.borderColor();
        if (line == null) return;
        for (double edge : rowEdges) {
            float at = y + (float) edge + LINE / 2;
            renderer.drawLine(x, at, x + width, at, line, LINE);
        }
        for (double edge : columnEdges) {
            float at = x + (float) edge + LINE / 2;
            renderer.drawLine(at, y, at, y + height, line, LINE);
        }
    }
}
