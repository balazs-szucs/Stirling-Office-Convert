package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.GeneralPath;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlyphWidthSyncTest {

    @TempDir
    Path dir;

    // A font with 256 units per em: one hmtx unit is 3.90625 glyph-space units, so a width of 600
    // rebuilt into the program as round(600 * 256 / 1000) = 154 units reads back as 601.5625, more
    // than the unit PDF/A allows between the dictionary and the program.
    private static final int ADVANCE_A = 128;

    private static final int ADVANCE_B = 154;

    private static final int DICT_A = 500;

    private static final int DICT_B = 600;

    @Test
    void simpleTrueTypeWidthsAreRewrittenFromTheProgram() throws Exception {
        Path in = dir.resolve("widths-in.pdf");
        writeSimple(in);
        assertTrue(VeraPdf.failures(in, PdfALevel.A2B).containsKey("6.2.11.5-1"),
                VeraPdf.failures(in, PdfALevel.A2B).toString());
        Path out = dir.resolve("widths-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFont font = d.getPage(0).getResources().getFont(COSName.getPDFName("A"));
            assertEquals(Math.round(ADVANCE_A * 1000f / 256), font.getWidth('A'));
            assertEquals(Math.round(font.getWidthFromFont('B')), font.getWidth('B'));
            assertEquals(602, font.getWidth('B'));
        }
    }

    @Test
    void cidFontWidthsAreRewrittenFromTheProgram() throws Exception {
        Path in = dir.resolve("cid-widths-in.pdf");
        writeCid(in);
        assertTrue(VeraPdf.failures(in, PdfALevel.A2B).containsKey("6.2.11.5-1"),
                VeraPdf.failures(in, PdfALevel.A2B).toString());
        Path out = dir.resolve("cid-widths-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDType0Font font = (PDType0Font) d.getPage(0).getResources().getFont(COSName.getPDFName("A"));
            PDCIDFont cid = font.getDescendantFont();
            assertEquals(Math.round(ADVANCE_A * 1000f / 256), font.getWidth(65));
            assertEquals(Math.round(font.getWidthFromFont(66)), font.getWidth(66));
            assertEquals(602, font.getWidth(66));
            assertTrue(cid.getCOSObject().getDictionaryObject(COSName.W) instanceof COSArray);
        }
    }

    static void writeSimple(Path in) throws Exception {
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 24 Tf 50 700 Td (AB) Tj ET",
                    PDFontFactory.createFont(simpleDict(d, program())));
            d.save(in.toFile());
        }
    }

    static void writeCid(Path in) throws Exception {
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 24 Tf 50 700 Td <00410042> Tj ET",
                    PDFontFactory.createFont(cidDict(d, program())));
            d.save(in.toFile());
        }
    }

    private static byte[] program() throws Exception {
        TrueTypeWriter w = new TrueTypeWriter(256);
        int a = w.addOutline(square(), ADVANCE_A);
        int b = w.addOutline(square(), ADVANCE_B);
        TreeMap<Integer, Integer> unicode = new TreeMap<>(Map.of(0x41, a, 0x42, b));
        TreeMap<Integer, Integer> mac = new TreeMap<>(Map.of(0x41, a, 0x42, b));
        byte[] cmap = Cmaps.table(List.of(new Cmaps.Subtable(3, 1, unicode), new Cmaps.Subtable(1, 0, mac)));
        return w.build("TestWidths", cmap);
    }

    private static GeneralPath square() {
        GeneralPath p = new GeneralPath();
        p.moveTo(10, 0);
        p.lineTo(110, 0);
        p.lineTo(110, 200);
        p.lineTo(10, 200);
        p.closePath();
        return p;
    }

    private static COSDictionary simpleDict(PDDocument d, byte[] program) throws Exception {
        COSDictionary f = new COSDictionary();
        f.setItem(COSName.TYPE, COSName.FONT);
        f.setItem(COSName.SUBTYPE, COSName.TRUE_TYPE);
        f.setName(COSName.BASE_FONT, "TestWidths");
        f.setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING);
        f.setInt(COSName.FIRST_CHAR, 65);
        f.setInt(COSName.LAST_CHAR, 66);
        COSArray widths = new COSArray();
        widths.add(COSInteger.get(DICT_A));
        widths.add(COSInteger.get(DICT_B));
        f.setItem(COSName.WIDTHS, widths);
        f.setItem(COSName.FONT_DESC, descriptor(d, program, 32));
        return f;
    }

    private static COSDictionary cidDict(PDDocument d, byte[] program) throws Exception {
        COSStream map = d.getDocument().createCOSStream();
        ByteBuffer buf = ByteBuffer.allocate(67 * 2);
        buf.putShort(65 * 2, (short) 1);
        buf.putShort(66 * 2, (short) 2);
        try (OutputStream o = map.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(buf.array());
        }
        COSDictionary cid = new COSDictionary();
        cid.setItem(COSName.TYPE, COSName.FONT);
        cid.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
        cid.setName(COSName.BASE_FONT, "TestWidths");
        COSDictionary info = new COSDictionary();
        info.setString(COSName.REGISTRY, "Adobe");
        info.setString(COSName.ORDERING, "Identity");
        info.setInt(COSName.SUPPLEMENT, 0);
        cid.setItem(COSName.CIDSYSTEMINFO, info);
        cid.setItem(COSName.FONT_DESC, descriptor(d, program, 4));
        cid.setInt(COSName.DW, 1000);
        COSArray list = new COSArray();
        list.add(COSInteger.get(DICT_A));
        list.add(COSInteger.get(DICT_B));
        COSArray w = new COSArray();
        w.add(COSInteger.get(65));
        w.add(list);
        cid.setItem(COSName.W, w);
        cid.setItem(COSName.CID_TO_GID_MAP, map);
        COSDictionary t0 = new COSDictionary();
        t0.setItem(COSName.TYPE, COSName.FONT);
        t0.setItem(COSName.SUBTYPE, COSName.TYPE0);
        t0.setName(COSName.BASE_FONT, "TestWidths");
        t0.setItem(COSName.ENCODING, COSName.IDENTITY_H);
        COSArray kids = new COSArray();
        kids.add(cid);
        t0.setItem(COSName.DESCENDANT_FONTS, kids);
        COSStream tu = d.getDocument().createCOSStream();
        try (OutputStream o = tu.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(("/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n"
                    + "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> def\n"
                    + "/CMapName /TestWidths def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\n"
                    + "endcodespacerange\n2 beginbfchar\n<0041> <0041>\n<0042> <0042>\nendbfchar\nendcmap\n"
                    + "CMapName currentdict /CMap defineresource pop end end").getBytes(StandardCharsets.US_ASCII));
        }
        t0.setItem(COSName.TO_UNICODE, tu);
        return t0;
    }

    private static COSDictionary descriptor(PDDocument d, byte[] program, int flags) throws Exception {
        COSStream file = d.getDocument().createCOSStream();
        try (OutputStream o = file.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(program);
        }
        file.setInt(COSName.LENGTH1, program.length);
        PDFontDescriptor fd = new PDFontDescriptor(new COSDictionary());
        fd.setFontName("TestWidths");
        fd.setFlags(flags);
        fd.setFontBoundingBox(new org.apache.pdfbox.pdmodel.common.PDRectangle(-1000, -1000, 2000, 2000));
        fd.setItalicAngle(0);
        fd.setAscent(797);
        fd.setDescent(-199);
        fd.setCapHeight(700);
        fd.setStemV(80);
        fd.setMissingWidth(500);
        fd.getCOSObject().setItem(COSName.FONT_FILE2, file);
        return fd.getCOSObject();
    }
}
