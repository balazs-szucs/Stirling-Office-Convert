package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HeaderlessSalvageTest {

    @TempDir
    Path dir;

    @Test
    void headerlessFragmentWithUntypedPageLeafIsSalvaged() throws IOException {
        String content = "BT /F1 24 Tf 72 720 Td (salvaged) Tj ET";
        String pdf = """
                19 0 obj<</Pages 41 0 R/Type /Catalog>>endobj
                41 0 obj<</Kids[42 0 R]/Count 1/Type/Pages>>endobj
                42 0 obj<</Resources<</Font<</F1 43 0 R>>>>/Contents 44 0 R/MediaBox[0 0 612 792]>>endobj
                43 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>endobj
                """
                + "44 0 obj<</Length " + content.length() + ">>stream\n" + content + "\nendstream endobj\n";
        Path file = dir.resolve("fragment.pdf");
        Files.write(file, pdf.getBytes(StandardCharsets.ISO_8859_1));

        try (PDDocument doc = PdfFiles.open(file, null)) {
            assertEquals(1, doc.getNumberOfPages());
        }
    }
}
