package stirling.software.officeconvert;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;

import stirling.software.officeconvert.markdown.MarkdownWriter;

public final class PdfToMarkdown {

    private static final int MAX_OUTLINE_HEADINGS = 10_000;

    private PdfToMarkdown() {}

    public static void convert(Path pdf, Path markdown, PdfToDocx.Options options) throws IOException {
        // Harvest the outline from the document the conversion itself opens
        // (password and repair aware), instead of loading the file plainly first.
        PdfToDocx.convertWithDocument(pdf, markdown, options,
                doc -> out -> new MarkdownWriter(out, options.pictures(), MarkdownWriter.Layout.SINGLE_FILE,
                        outlineHeadings(doc)));
    }

    public static void convert(PDDocument doc, OutputStream out, PdfToDocx.Options options) throws IOException {
        List<MarkdownWriter.OutlineHeading> headings = outlineHeadings(doc);
        PdfToDocx.convert(doc, out, options,
                o -> new MarkdownWriter(o, options.pictures(), MarkdownWriter.Layout.SINGLE_FILE, headings));
    }

    public static void convertPackage(PDDocument doc, OutputStream zip, PdfToDocx.Options options) throws IOException {
        List<MarkdownWriter.OutlineHeading> headings = outlineHeadings(doc);
        PdfToDocx.convert(doc, zip, options,
                o -> new MarkdownWriter(o, options.pictures(), MarkdownWriter.Layout.PACKAGE, headings));
    }

    // PDF outline entries in document order, level by nesting depth. A malformed
    // outline costs the promotions, never the conversion.
    static List<MarkdownWriter.OutlineHeading> outlineHeadings(PDDocument doc) {
        List<MarkdownWriter.OutlineHeading> out = new ArrayList<>();
        try {
            PDDocumentOutline outline = doc.getDocumentCatalog().getDocumentOutline();
            if (outline != null) {
                walk(outline, 1, out);
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }

    private static void walk(PDOutlineNode node, int level, List<MarkdownWriter.OutlineHeading> out) {
        if (level > 6 || out.size() >= MAX_OUTLINE_HEADINGS) {
            return;
        }
        for (PDOutlineItem item : node.children()) {
            String title = item.getTitle();
            if (title != null && !title.isBlank()) {
                out.add(new MarkdownWriter.OutlineHeading(title, level));
            }
            walk(item, level + 1, out);
        }
    }
}
