package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.topdf.io.BoundedZip;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.testing.ZipBytes;

/**
 * Hostile-container matrix for the zip readers: duplicate entry names, symbolic-link entries, declared sizes and
 * inflate ratios are refused by the shared BoundedZip/OfficeZip guards before any part is read, whatever the
 * container (Office package, EPUB/HTML package, OpenDocument, OFD, iWork bundle).
 */
class ZipHardeningTest {

    @TempDir
    Path dir;

    private record Raw(String name, byte[] data, boolean deflate, int extAttrs) {
        static Raw of(String n, byte[] d) { return new Raw(n, d, false, 0); }
        static Raw deflated(String n, byte[] d) { return new Raw(n, d, true, 0); }
        static Raw symlink(String n, String target) {
            return new Raw(n, target.getBytes(StandardCharsets.UTF_8), false, 0xA1FF0000);
        }
    }

    private static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        while (!d.finished()) {
            out.write(buf, 0, d.deflate(buf));
        }
        d.end();
        return out.toByteArray();
    }

    /** A zip written byte by byte: ZipOutputStream refuses duplicate names and cannot set Unix external attributes. */
    private static byte[] rawZip(List<Raw> entries) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        List<Object[]> cds = new ArrayList<>();
        for (Raw e : entries) {
            byte[] stored = e.deflate() ? deflate(e.data()) : e.data();
            int method = e.deflate() ? 8 : 0;
            CRC32 crc = new CRC32();
            crc.update(e.data());
            byte[] name = e.name().getBytes(StandardCharsets.UTF_8);
            ByteBuffer h = ByteBuffer.allocate(30 + name.length).order(ByteOrder.LITTLE_ENDIAN);
            h.putInt(0x04034b50).putShort((short) 20).putShort((short) 0x0800).putShort((short) method)
                    .putInt(0).putInt((int) crc.getValue()).putInt(stored.length).putInt(e.data().length)
                    .putShort((short) name.length).putShort((short) 0).put(name);
            int offset = body.size();
            body.write(h.array());
            body.write(stored);
            cds.add(new Object[] {e, name, method, crc.getValue(), stored.length, offset});
        }
        int cdStart = body.size();
        for (Object[] c : cds) {
            Raw e = (Raw) c[0];
            byte[] name = (byte[]) c[1];
            ByteBuffer cd = ByteBuffer.allocate(46 + name.length).order(ByteOrder.LITTLE_ENDIAN);
            cd.putInt(0x02014b50).putShort((short) ((3 << 8) | 20)).putShort((short) 20)
                    .putShort((short) 0x0800).putShort((short) (int) c[2]).putInt(0)
                    .putInt((int) ((Number) c[3]).longValue()).putInt((int) ((Number) c[4]).longValue())
                    .putInt(e.data().length)
                    .putShort((short) name.length).putShort((short) 0).putShort((short) 0).putShort((short) 0)
                    .putShort((short) 0).putInt(e.extAttrs()).putInt((int) ((Number) c[5]).longValue()).put(name);
            body.write(cd.array());
        }
        ByteBuffer end = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        end.putInt(0x06054b50).putShort((short) 0).putShort((short) 0)
                .putShort((short) entries.size()).putShort((short) entries.size())
                .putInt(body.size() - cdStart).putInt(cdStart).putShort((short) 0);
        body.write(end.array());
        return body.toByteArray();
    }

    private Path write(String name, byte[] bytes) throws IOException {
        return Files.write(dir.resolve(name), bytes);
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void duplicateEntryNamesAreRefusedWhicheverSpellingCollides() throws IOException {
        List<List<Raw>> variants = List.of(
                List.of(Raw.of("content.xml", utf8("one")), Raw.of("content.xml", utf8("two"))),
                List.of(Raw.of("/content.xml", utf8("one")), Raw.of("content.xml", utf8("two"))),
                List.of(Raw.of("a\\b.txt", utf8("one")), Raw.of("a/b.txt", utf8("two"))));
        int i = 0;
        for (List<Raw> variant : variants) {
            Path file = write("dup" + i++ + ".zip", rawZip(variant));
            IOException e = assertThrows(IOException.class, () -> BoundedZip.open(file), "variant " + i);
            assertTrue(e.getMessage().contains("appears twice"), e.getMessage());
            assertThrows(IOException.class, () -> BoundedZip.inflatedSize(file, List.of("content.xml"), 1 << 20));
        }
    }

    @Test
    void symbolicLinkEntriesAreRefused() throws IOException {
        Path file = write("link.zip", rawZip(List.of(
                Raw.symlink("index.html", "../outside.html"), Raw.of("real.txt", utf8("hello")))));
        IOException e = assertThrows(IOException.class, () -> BoundedZip.open(file));
        assertTrue(e.getMessage().contains("symbolic link"), e.getMessage());
        Path office = write("link.docx", rawZip(List.of(Raw.symlink("word/media/link.png", "../../secret"))));
        IOException oe = assertThrows(IOException.class, () -> OfficeZip.open(office));
        assertTrue(oe.getMessage() != null && oe.getMessage().contains("symbolic link"), String.valueOf(oe));
    }

    @Test
    void aPartDeclaredPastTheEntryLimitIsRefusedAtOpen() throws IOException {
        Path file = write("declared.zip",
                ZipBytes.declareSize(new ZipBytes().add("part", utf8("0123456789")).bytes(), "part", 2 << 20));
        OfficeZip.Limits limits = new OfficeZip.Limits(10, 1 << 20, 1L << 30, 0, 0);
        IOException e = assertThrows(OfficeZip.Oversized.class, () -> BoundedZip.open(file, limits));
        assertTrue(e.getMessage().contains("too large"), e.getMessage());
    }

    @Test
    void aPackageInflatingPastTheRatioAsAWholeIsRefusedAtOpen() throws IOException {
        byte[] zeros = new byte[64 << 20];
        Path file = write("bomb.zip", rawZip(List.of(Raw.deflated("big", zeros))));
        assertTrue(Files.size(file) < (1 << 20), "compressed probe should stay small");
        IOException e = assertThrows(OfficeZip.Oversized.class, () -> BoundedZip.open(file));
        assertTrue(e.getMessage().contains("zip bomb"), e.getMessage());
    }

    @Test
    void densePartsShareOneInflateBudgetAcrossReads() throws IOException {
        byte[] zeros = new byte[20 << 20];
        byte[] padding = new byte[30 << 20];
        new Random(42).nextBytes(padding);
        Path file = write("dense.zip", rawZip(List.of(
                Raw.deflated("z1", zeros), Raw.deflated("z2", zeros), Raw.deflated("z3", zeros),
                Raw.deflated("pad", padding))));
        try (BoundedZip zip = BoundedZip.open(file)) {
            assertTrue(zip.read(zip.entry("z1"), 64L << 20).length == zeros.length);
            assertTrue(zip.read(zip.entry("z2"), 64L << 20).length == zeros.length);
            IOException e = assertThrows(OfficeZip.Oversized.class,
                    () -> zip.read(zip.entry("z3"), 64L << 20));
            assertTrue(e.getMessage().contains("zip bomb"), e.getMessage());
        }
    }

    private Path epub(List<Raw> entries) throws IOException {
        List<Raw> all = new ArrayList<>();
        all.add(Raw.of("mimetype", utf8("application/epub+zip")));
        all.addAll(entries);
        return write("book.epub", rawZip(all));
    }

    private static List<Raw> epubParts(String chapterName, String href, String chapterBody) {
        String container = "<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>";
        String opf = "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Hostile Book</dc:title></metadata>"
                + "<manifest><item id=\"c1\" href=\"" + href + "\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>";
        String chapter = "<?xml version='1.0'?><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title>"
                + "</head><body>" + chapterBody + "</body></html>";
        return List.of(Raw.of("META-INF/container.xml", utf8(container)), Raw.of("OEBPS/content.opf", utf8(opf)),
                Raw.of(chapterName, utf8(chapter)));
    }

    private IOException convertRefused(Path in) {
        return assertThrows(IOException.class,
                () -> OfficeToPdf.convert(in, dir.resolve("out.pdf"),
                        OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
    }

    @Test
    void anEpubWithADuplicatedChapterIsRefused() throws IOException {
        List<Raw> parts = new ArrayList<>(epubParts("OEBPS/text/one.xhtml", "text/one.xhtml", "<p>FIRST</p>"));
        parts.add(Raw.of("OEBPS/text/one.xhtml", utf8("<html><body><p>SECOND</p></body></html>")));
        IOException e = convertRefused(epub(parts));
        assertTrue(e.getMessage().contains("appears twice"), e.getMessage());
    }

    @Test
    void anEpubChapterInflatingLikeABombIsRefused() throws IOException {
        byte[] big = new byte[60 << 20];
        Arrays.fill(big, (byte) 'x');
        List<Raw> parts = epubParts("OEBPS/text/one.xhtml", "text/one.xhtml", new String(big, StandardCharsets.ISO_8859_1));
        List<Raw> all = new ArrayList<>();
        for (Raw r : parts) {
            all.add(r.name().endsWith("one.xhtml") ? Raw.deflated(r.name(), r.data()) : r);
        }
        IOException e = convertRefused(epub(all));
        assertTrue(e.getMessage().contains("zip bomb"), e.getMessage());
    }

    @Test
    void anEpubWithASymbolicLinkChapterIsRefused() throws IOException {
        List<Raw> parts = new ArrayList<>();
        for (Raw r : epubParts("OEBPS/text/one.xhtml", "text/one.xhtml", "<p>LINK</p>")) {
            parts.add(r.name().endsWith("one.xhtml") ? Raw.symlink(r.name(), "/etc/passwd") : r);
        }
        IOException e = convertRefused(epub(parts));
        assertTrue(e.getMessage().contains("symbolic link"), e.getMessage());
    }

    @Test
    void anEpubSpineEscapingThePackageIsRefused() throws IOException {
        List<Raw> parts = epubParts("../../evil.xhtml", "../../evil.xhtml", "<p>EVIL</p>");
        IOException e = convertRefused(epub(parts));
        assertTrue(e.getMessage().contains("invalid chapter path"), e.getMessage());
    }

    @Test
    void aComicArchiveIsNotAnOfficeDocument() throws IOException {
        Path cbz = dir.resolve("comic.cbz");
        try (java.io.OutputStream os = Files.newOutputStream(cbz); ZipOutputStream zip = new ZipOutputStream(os)) {
            zip.putNextEntry(new ZipEntry("../evil.png"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("page1.png"));
            zip.write(new byte[] {(byte) 0x89, 'P', 'N', 'G'});
            zip.closeEntry();
        }
        IOException e = assertThrows(IOException.class, () -> OfficeToPdf.convert(cbz, dir.resolve("comic.pdf")));
        assertTrue(e instanceof UnsupportedFormatException, e.toString());
        assertTrue(e.getMessage().contains("Not an Office document"), e.getMessage());
        assertFalse(Files.exists(dir.getParent().resolve("evil.png")));
    }

    @Test
    void aZTxtBookInflatingPastTheTextLimitIsRefused() throws IOException {
        byte[] inflated = new byte[80 << 20];
        Arrays.fill(inflated, (byte) 'a');
        Deflater d = new Deflater();
        d.setInput(inflated);
        d.finish();
        ByteArrayOutputStream zout = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        while (!d.finished()) {
            zout.write(buf, 0, d.deflate(buf));
        }
        d.end();
        byte[] zlib = zout.toByteArray();
        MobiWriter w = MobiWriter.create();
        byte[] head = new byte[32];
        MobiWriter.put16(head, 0, 0x012c);
        MobiWriter.put16(head, 2, (zlib.length + 999) / 1000);
        // the header understates the text: the inflate loop's own limit is what must stop it
        MobiWriter.put32(head, 4, 60L << 20);
        MobiWriter.put16(head, 8, 8192);
        head[18] = 1;
        w.records.set(0, head);
        for (int i = 0; i < zlib.length; i += 1000) {
            w.add(Arrays.copyOfRange(zlib, i, Math.min(zlib.length, i + 1000)));
        }
        Path in = write("ztxtbomb.pdb", w.build("zTXTGPlm"));
        IOException e = assertThrows(IOException.class, () -> MobiBook.read(in));
        assertTrue(e.getMessage().contains("larger than"), e.getMessage());
    }

    @Test
    void synthZipHardeningTrioConvertsOnlyTheSpineChapters() throws IOException {
        Path in = copyResource("/synth/zip-hardening/input.epub", "input.epub");
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text;
        int pages;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            pages = doc.getNumberOfPages();
            text = new PDFTextStripper().getText(doc);
            assertTrue("Zip Hardening Trio".equals(doc.getDocumentInformation().getTitle()));
        }
        assertTrue(text.contains("REALONEMARKER"), text);
        assertTrue(text.contains("REALTWOMARKER"), text);
        assertFalse(text.contains("EVILSLIPMARKER"), text);
        assertFalse(text.contains("DECOYMARKER"), text);
        assertFalse(text.contains("WINDECOYMARKER"), text);
        Path expected = copyResource("/synth/zip-hardening/output.pdf", "expected.pdf");
        try (PDDocument doc = Loader.loadPDF(expected.toFile())) {
            assertTrue(doc.getNumberOfPages() == pages,
                    "pages " + doc.getNumberOfPages() + " vs " + pages);
            String expectedText = new PDFTextStripper().getText(doc).replaceAll("\\s+", " ").trim();
            assertTrue(expectedText.equals(text.replaceAll("\\s+", " ").trim()),
                    "expected [" + expectedText + "] got [" + text.replaceAll("\\s+", " ").trim() + "]");
        }
    }

    private Path copyResource(String resource, String name) throws IOException {
        Path target = dir.resolve(name);
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertTrue(in != null, "missing test resource " + resource);
            Files.copy(in, target);
        }
        return target;
    }
}
