package stirling.software.officeconvert.topdf.xlsx;

import java.util.List;

record RawRow(int index, double height, boolean custom, boolean hidden, int style, List<Cell> cells, int thickEdges) {

    // volatileFormula: the cell's <f> calls a volatile function, so its stored value is kept, never recalculated
    record Cell(int col, int style, String type, String value, RichText inline, boolean volatileFormula) {}

    boolean hasHeight() {
        return !Double.isNaN(height);
    }
}
