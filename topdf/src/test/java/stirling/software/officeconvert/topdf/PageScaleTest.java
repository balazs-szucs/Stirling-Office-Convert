package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;

class PageScaleTest {

    @TempDir
    Path dir;

    @Test
    void scaledPagesCarryTheirNamedDestinationsAndLinksWithThem() throws IOException {
        Path made = dir.resolve("made.pdf");
        try (PdfOutput out = new PdfOutput(FontLibrary.of(List.of(dir)))) {
            try (PdfCanvas canvas = out.newPage(612, 792)) {
                canvas.destination("bm:Mark", 72, 100);
                canvas.linkTo(72, 100, 60, 12, "bm:Mark");
            }
            try (var sink = Files.newOutputStream(made)) {
                out.save(sink);
            }
        }
        Path shrunk = dir.resolve("shrunk.pdf");
        try (var sink = Files.newOutputStream(shrunk)) {
            PageScale.shrink(made, 0.5f, sink);
        }
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(shrunk))) {
            assertEquals(306, doc.getPage(0).getMediaBox().getWidth(), 0.1);
            var dest = doc.getDocumentCatalog().findNamedDestinationPage(new PDNamedDestination("Mark"));
            PDPageXYZDestination xyz = assertInstanceOf(PDPageXYZDestination.class, dest);
            assertEquals(0, xyz.retrievePageNumber());
            assertEquals(36, xyz.getLeft(), 1);
            assertEquals((792 - 100) / 2f, xyz.getTop(), 1);
            PDAnnotationLink link = null;
            for (PDAnnotation a : doc.getPage(0).getAnnotations()) {
                if (a instanceof PDAnnotationLink candidate) {
                    link = candidate;
                }
            }
            PDPageXYZDestination target = assertInstanceOf(PDPageXYZDestination.class, link.getDestination());
            assertEquals(36, target.getLeft(), 1);
            assertEquals((792 - 100) / 2f, target.getTop(), 1);
        }
    }
}
