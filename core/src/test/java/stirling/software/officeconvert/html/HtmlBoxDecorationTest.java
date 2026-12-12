package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;

/**
 * A decorated box that fragments across print pages must clone its border and background on every
 * fragment (CSS Fragmentation 3, box-decoration-break), not slice them off at the break edges.
 * Undecorated boxes keep the slice default and carry no clone declaration.
 */
class HtmlBoxDecorationTest {

    static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    static final String CLONE = "-webkit-box-decoration-break:clone;box-decoration-break:clone;";

    static Paragraph para(String text) {
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text(text, TEXT, null, -1));
        p.sourceTop = 100;
        return p;
    }

    static Section page() {
        Section s = new Section();
        s.pageWidth = 595;
        s.pageHeight = 842;
        s.marginLeft = 60;
        s.marginRight = 60;
        s.marginTop = 72;
        s.marginBottom = 72;
        s.columns.add(new float[] {475f, 15});
        return s;
    }

    static String html(Consumer<DocSink> body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter w = new HtmlWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            body.accept(w);
            w.finish(page(), null, new Numbering(), styles, "t", null);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    static void block(DocSink w, Object b) {
        try {
            w.block((stirling.software.officeconvert.model.Block) b);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shadedAndBorderedParagraphsCloneOnFragmentation() throws IOException {
        Paragraph shaded = para("Shaded words");
        shaded.shading = 0xD9E2F3;
        Paragraph ruled = para("Ruled words");
        ruled.borderBottom = 1.5f;
        ruled.borderBottomRgb = 0xFF0000;
        String out = html(w -> {
            block(w, shaded);
            block(w, ruled);
        });
        assertTrue(out.contains("background-color:#d9e2f3;" + CLONE), out);
        assertTrue(out.contains("border-bottom:1.5pt solid #ff0000;" + CLONE), out);
    }

    @Test
    void plainParagraphKeepsSliceDefault() throws IOException {
        String out = html(w -> block(w, para("Plain words")));
        assertFalse(out.contains("box-decoration-break"), out);
    }

    @Test
    void filledBorderedTextBoxClonesOnFragmentation() throws IOException {
        Paragraph host = para("Host words");
        host.inlines.addFirst(new Inline.TextBox(40, 120, 200, 80, 0xDDEEFF, 4, 4, 6,
                List.of(para("Boxed words")), 0xFF0000, 1.5f, true, false));
        String out = html(w -> block(w, host));
        assertTrue(out.contains("background-color:#ddeeff;"), out);
        assertTrue(out.contains("border:1.5pt solid #ff0000;"), out);
        assertTrue(out.contains("border-radius:6pt;" + CLONE), out);
    }

    @Test
    void borderedShadedCellClonesOnFragmentation() throws IOException {
        Table t = new Table();
        t.columnWidths.add(200f);
        Table.Row row = new Table.Row();
        Table.Cell cell = new Table.Cell();
        cell.top = new Table.Border(1f, 0x112233);
        cell.bottom = new Table.Border(1f, 0x112233);
        cell.left = new Table.Border(1f, 0x112233);
        cell.right = new Table.Border(1f, 0x112233);
        cell.shading = 0xFCE4D6;
        cell.paragraphs.add(para("Cell words"));
        row.cells.add(cell);
        t.rows.add(row);
        String out = html(w -> block(w, t));
        assertTrue(out.contains("background-color:#fce4d6;" + CLONE), out);
    }

    @Test
    void plainCellKeepsSliceDefault() throws IOException {
        Table t = new Table();
        t.columnWidths.add(200f);
        Table.Row row = new Table.Row();
        Table.Cell cell = new Table.Cell();
        cell.paragraphs.add(para("Cell words"));
        row.cells.add(cell);
        t.rows.add(row);
        String out = html(w -> block(w, t));
        assertFalse(out.contains("box-decoration-break"), out);
    }
}
