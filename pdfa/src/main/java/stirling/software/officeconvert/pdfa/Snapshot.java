package stirling.software.officeconvert.pdfa;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.extract.PdfFiles;

// The page and font dictionaries of a document, enumerated once so the conversion passes do not each walk the
// page tree or the resource font entries again. Pages are taken after the page tree is repaired; no conversion
// pass adds, removes or reorders pages, so the list stays current. Fonts are taken from the content graph at the
// point the font repair passes run, after page scaling and name shortening, and only those passes consume them.
final class Snapshot {

    static final AtomicInteger PAGE_BUILDS = new AtomicInteger();

    static final AtomicInteger FONT_BUILDS = new AtomicInteger();

    record FontEntry(COSDictionary fonts, COSName name, COSDictionary font) {}

    private final List<COSDictionary> pages;

    private List<FontEntry> fonts;

    private Snapshot(List<COSDictionary> pages) {
        this.pages = pages;
    }

    static Snapshot of(PDDocument doc) throws java.io.IOException {
        return new Snapshot(pageDicts(doc));
    }

    static List<COSDictionary> pageDicts(PDDocument doc) throws java.io.IOException {
        PAGE_BUILDS.incrementAndGet();
        List<COSDictionary> out = new ArrayList<>();
        int index = 0;
        for (PDPage page : doc.getPages()) {
            if ((index++ & 1023) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            out.add(page.getCOSObject());
        }
        return List.copyOf(out);
    }

    List<COSDictionary> pages() {
        return pages;
    }

    List<FontEntry> fonts(ContentGraph graph) {
        if (fonts == null) {
            FONT_BUILDS.incrementAndGet();
            List<FontEntry> out = new ArrayList<>();
            for (COSDictionary res : graph.resources()) {
                COSDictionary dict = ContentGraph.dict(res.getDictionaryObject(COSName.FONT));
                if (dict == null) {
                    continue;
                }
                for (COSName name : dict.keySet()) {
                    COSDictionary font = ContentGraph.dict(dict.getDictionaryObject(name));
                    if (font != null) {
                        out.add(new FontEntry(dict, name, font));
                    }
                }
            }
            fonts = List.copyOf(out);
        }
        return fonts;
    }
}
