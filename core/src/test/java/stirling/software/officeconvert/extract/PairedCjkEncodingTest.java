package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class PairedCjkEncodingTest {

    @Test
    void xiaobiaosongReadsChineseNotWinAnsiMojibake() throws IOException {
        String text = text("xiaobiaosong-gb2312.pdf");
        assertTrue(text.contains("目录"), text);
        assertTrue(text.contains("红军作战"), text);
        assertFalse(text.contains("£"), text);
    }

    @Test
    void simfangVariantReadsChineseNotWinAnsiMojibake() throws IOException {
        String text = text("simfang-variant.pdf");
        assertTrue(text.contains("全世界无产者"), text);
        assertFalse(text.contains("È"), text);
    }

    private static String text(String fixture) throws IOException {
        byte[] bytes;
        try (InputStream in = PairedCjkEncodingTest.class.getResourceAsStream("/extract/" + fixture)) {
            bytes = in.readAllBytes();
        }
        try (PDDocument document = Loader.loadPDF(bytes)) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            PageData page = pages.getFirst();
            return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                    .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                    .map(g -> g.text)
                    .collect(Collectors.joining()).replace(" ", "").replace("\u3000", "");
        }
    }
}
