package stirling.software.officeconvert.pdfa;

import java.io.InterruptedIOException;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.extract.PdfFiles;

/** Sets {@code /Tabs /S} (structure order) on every page of a tagged document. {@code /S} is the only tab order
 * PDF/UA-1 accepts and one PDF/UA-2 accepts alongside {@code /A} and {@code /W}, so it is safe at every level. */
final class TabOrder {

    private static final COSName TABS = COSName.getPDFName("Tabs");

    private TabOrder() {}

    static void run(PDDocument doc, Report report) throws InterruptedIOException {
        COSDictionary root = ContentGraph.dict(doc.getDocumentCatalog().getCOSObject()
                .getDictionaryObject(COSName.STRUCT_TREE_ROOT));
        if (root == null) {
            return;
        }
        int changed = 0;
        for (PDPage page : doc.getPages()) {
            PdfFiles.stopIfInterrupted();
            COSDictionary p = page.getCOSObject();
            if (!"S".equals(p.getNameAsString(TABS))) {
                p.setName(TABS, "S");
                changed++;
            }
        }
        if (changed > 0) {
            report.warn("Set the tab order of " + changed + (changed == 1 ? " page" : " pages")
                    + " to structure order (/Tabs /S)");
        }
    }
}
