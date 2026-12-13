package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Warnings;

class RichMediaAnnotationsTest {

    private static final List<String> SUBTYPES = List.of("RichMedia", "Sound", "Movie", "3D");

    @TempDir Path dir;

    @Test
    void synthTrioMatchesGoldenText() throws IOException {
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/richmedia/output.txt")) {
            assertTrue(in != null, "synth/richmedia/output.txt missing");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        String actual;
        try (InputStream in = getClass().getResourceAsStream("/synth/richmedia/input.pdf");
                PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
            actual = PdfToText.text(doc, PdfToDocx.Options.defaults()).strip();
        }
        assertEquals(expected, actual);
    }

    @Test
    void docxWarnsMediaNotCarriedAndShowsPosterAppearances() throws IOException {
        Path docx = dir.resolve("out.docx");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(synthPdf(), docx,
                OfficeConvert.Settings.defaults());
        assertNamedMediaWarnings(List.copyOf(result.warnings()), result.partial());
        List<String> entries = zipEntries(Files.readAllBytes(docx));
        assertEquals(4, entries.stream().filter(n -> n.startsWith("word/media/image")).count(), entries::toString);
        assertTrue(zipText(Files.readAllBytes(docx)).contains("poster"), "captions kept");
        assertFalse(zipText(Files.readAllBytes(docx)).contains("FAKE-"), "embedded media bytes must not be carried");
    }

    @Test
    void epubWarnsMediaNotCarriedAndShowsPosterAppearances() throws IOException {
        Path epub = dir.resolve("out.epub");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(synthPdf(), epub,
                OfficeConvert.Settings.defaults());
        assertNamedMediaWarnings(List.copyOf(result.warnings()), result.partial());
        byte[] bytes = Files.readAllBytes(epub);
        List<String> entries = zipEntries(bytes);
        assertEquals(4, entries.stream().filter(n -> n.startsWith("OEBPS/images/p")).count(), entries::toString);
        assertTrue(zipText(bytes).contains("Sound poster is green."), "captions kept");
        assertFalse(zipText(bytes).contains("FAKE-"), "embedded media bytes must not be carried");
    }

    @Test
    void svgWarnsMediaNotCarriedAndShowsPosterAppearances() throws IOException {
        Path svg = dir.resolve("out.svg");
        List<String> warnings;
        boolean partial;
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToSvg.convert(synthPdf(), svg, PdfToSvg.Options.defaults());
            warnings = sink.messages();
            partial = sink.partial();
        }
        assertNamedMediaWarnings(warnings, partial);
        String text = Files.readString(svg, StandardCharsets.UTF_8);
        assertTrue(count(text, "<image") >= 4, text);
        assertTrue(text.contains("Sound poster is green"), "captions kept");
        assertFalse(text.contains("FAKE-"), "embedded media bytes must not be carried");
    }

    @Test
    void hiddenMediaAnnotationIsNotWarned() throws IOException {
        Path pdf = dir.resolve("hidden-sound.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/richmedia/input.pdf");
                PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
            for (PDAnnotation a : doc.getPage(0).getAnnotations()) {
                if ("Sound".equals(a.getSubtype())) {
                    a.setAnnotationFlags(2);
                }
            }
            doc.save(pdf.toFile());
        }
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("hidden.docx"),
                OfficeConvert.Settings.defaults());
        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("Sound media")), result::toString);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("RichMedia media")), result::toString);
    }

    private static void assertNamedMediaWarnings(List<String> warnings, boolean partial) {
        assertTrue(partial, warnings::toString);
        for (String subtype : SUBTYPES) {
            assertTrue(warnings.stream().anyMatch(w -> w.contains(subtype + " media on page 1 not carried")),
                    subtype + " warning in " + warnings);
        }
        assertTrue(warnings.stream().anyMatch(w -> w.contains("RichMedia media on page 1")
                && w.contains("only its appearance is shown")), warnings::toString);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("RichMedia media on page 1")
                && w.contains("no appearance to show")), warnings::toString);
    }

    private Path synthPdf() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/richmedia/input.pdf")) {
            assertTrue(in != null, "synth/richmedia/input.pdf missing");
            Files.copy(in, pdf);
        }
        return pdf;
    }

    private static List<String> zipEntries(byte[] zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                names.add(e.getName());
            }
        }
        return names;
    }

    private static String zipText(byte[] zip) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                sb.append(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return sb.toString();
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            n++;
        }
        return n;
    }
}
