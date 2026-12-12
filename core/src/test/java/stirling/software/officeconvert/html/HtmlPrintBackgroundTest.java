package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;

class HtmlPrintBackgroundTest {

    static final RunStyle TEXT = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);
    static final String EXACT = "print-color-adjust:exact;-webkit-print-color-adjust:exact;";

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
        s.columns.add(new float[] {475f, 0});
        return s;
    }

    static String html(Consumer<DocSink> body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter w = new HtmlWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(TEXT);
            w.begin(styles, null);
            body.accept(w);
            w.finish(page(), null, null, styles, "t", null);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    static void block(DocSink w, Block b) {
        try {
            w.block(b);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void paragraphShadingPrintsExactly() throws IOException {
        Paragraph p = para("Shaded paragraph");
        p.shading = 0xD9E2F3;
        String html = html(w -> block(w, p));
        assertTrue(html.contains("background-color:#d9e2f3;" + EXACT), html);
    }

    @Test
    void runHighlightPrintsExactly() throws IOException {
        RunStyle hot = new RunStyle("Arial", 11, false, false, false, false, 0, 0xFFFF00, 0, false);
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("plain ", TEXT, null, -1));
        p.inlines.add(new Inline.Text("hot", hot, null, -1));
        p.sourceTop = 100;
        String html = html(w -> block(w, p));
        assertTrue(html.contains("background-color:#ffff00;" + EXACT), html);
    }

    @Test
    void cellShadingPrintsExactly() throws IOException {
        Table table = new Table();
        table.columnWidths.add(200f);
        Table.Row row = new Table.Row();
        Table.Cell cell = new Table.Cell();
        cell.shading = 0xFCE4D6;
        cell.add(para("Shaded cell"));
        row.cells.add(cell);
        table.rows.add(row);
        String html = html(w -> block(w, table));
        assertTrue(html.contains("background-color:#fce4d6;" + EXACT), html);
    }

    @Test
    void textBoxFillPrintsExactly() throws IOException {
        Paragraph host = para("Host paragraph");
        Paragraph inside = para("Boxed text");
        host.inlines.add(new Inline.TextBox(10, 10, 200, 60, 0xE2EFDA, 4, 4, 0,
                List.of(inside), -1, 0, false, false));
        String html = html(w -> block(w, host));
        assertTrue(html.contains("background-color:#e2efda;" + EXACT), html);
    }
}
