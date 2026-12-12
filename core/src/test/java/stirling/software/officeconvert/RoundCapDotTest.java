package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.Test;

class RoundCapDotTest {

    @Test
    void degenerateSubpathWithRoundCapPaintsAsDot() throws IOException {
        String svg = svg("0 0 1 RG 12 w 1 J 50 50 m 50 50 l S");
        assertTrue(svg.contains("<circle"), svg);
        assertTrue(svg.contains("r=\"6\"") || svg.contains("r=\"6.0\""), svg);
    }

    @Test
    void degenerateSubpathWithSquareCapPaintsAsSquare() throws IOException {
        String svg = svg("0 0 1 RG 12 w 2 J 50 50 m 50 50 l S");
        assertTrue(svg.contains("<rect x=\"44\" y=\"44\" width=\"12\" height=\"12\""), svg);
    }

    @Test
    void degenerateSubpathWithButtCapPaintsNothingExtra() throws IOException {
        String svg = svg("0 0 1 RG 12 w 0 J 50 50 m 50 50 l S 50 20 m 150 20 l S");
        assertEquals(0, count(svg, "<circle"), svg);
        assertEquals(0, count(svg, "<rect x=\"44\""), svg);
    }

    @Test
    void normalRoundCappedLineGetsNoSpuriousDot() throws IOException {
        String svg = svg("0 0 1 RG 12 w 1 J 20 50 m 180 50 l S");
        assertEquals(0, count(svg, "<circle"), svg);
    }

    private static long count(String text, String marker) {
        long n = 0;
        for (int at = 0; (at = text.indexOf(marker, at)) >= 0; at += marker.length()) {
            n++;
        }
        return n;
    }

    private static String svg(String content) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 100));
            document.addPage(page);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(document, 0, out, PdfToSvg.Options.defaults());
            return out.toString(StandardCharsets.UTF_8);
        }
    }
}
