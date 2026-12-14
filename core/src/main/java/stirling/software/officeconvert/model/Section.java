package stirling.software.officeconvert.model;

import java.util.ArrayList;
import java.util.List;

public final class Section {

    public float pageWidth;
    public float pageHeight;
    public float marginTop;
    public float marginBottom;
    public float marginLeft;
    public float marginRight;
    public float headerDistance;
    public float footerDistance;
    public boolean continuous;
    public final List<float[]> columns = new ArrayList<>();
    public boolean columnRule;
    // CSS column-fill:auto: fill each column to its full height instead of balancing the columns
    public boolean columnFillAuto;
    // definite height of a multi-column container in points, 0 when it has none
    public float columnHeight;
    // balance columns respecting orphan/widow lines (HTML multi-column only; DOCX sections never set it)
    public boolean columnWidowBalance;
    public boolean titlePage;
    public int pageNumberStart = 1;
    public float tailStretch;

    public Section copy() {
        Section s = new Section();
        s.pageWidth = pageWidth;
        s.pageHeight = pageHeight;
        s.marginTop = marginTop;
        s.marginBottom = marginBottom;
        s.marginLeft = marginLeft;
        s.marginRight = marginRight;
        s.headerDistance = headerDistance;
        s.footerDistance = footerDistance;
        s.continuous = continuous;
        s.columns.addAll(columns);
        s.columnRule = columnRule;
        s.columnFillAuto = columnFillAuto;
        s.columnHeight = columnHeight;
        s.columnWidowBalance = columnWidowBalance;
        s.titlePage = titlePage;
        s.pageNumberStart = pageNumberStart;
        s.tailStretch = tailStretch;
        return s;
    }

    public boolean samePage(Section o) {
        return Math.abs(pageWidth - o.pageWidth) < 1 && Math.abs(pageHeight - o.pageHeight) < 1;
    }
}
