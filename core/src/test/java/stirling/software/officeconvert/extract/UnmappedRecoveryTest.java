package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class UnmappedRecoveryTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private static final int UNNAMED_GID = 800;

    @TempDir Path dir;

    @Test
    void nullAndReplacementCharRecoverFromEmbeddedProgram() throws Exception {
        try (PDDocument doc = new PDDocument();
                InputStream ttf = PDType0Font.class.getResourceAsStream(FONT)) {
            PDType0Font font = PDType0Font.load(doc, ttf, true);
            UnicodeRecovery recovery = new UnicodeRecovery(new FontResolver());
            int code = codeOf(font, 'H');
            TextPosition tp = position(font, code);
            assertEquals("H", recovery.text(tp, null));
            assertEquals("H", recovery.text(tp, "\uFFFD"));
            assertEquals("e", recovery.text(position(font, codeOf(font, 'e')), null));
        }
    }

    @Test
    void identityCidFontWithoutToUnicodeConvertsToText() throws Exception {
        Path pdf = dir.resolve("identity-cid.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType0Font(identityFont(doc)));
            page.setResources(resources);
            PDStream stream = new PDStream(doc);
            try (OutputStream out = stream.createOutputStream()) {
                out.write("BT /F1 20 Tf 72 720 Td <00480065006C006C006F> Tj ET"
                        .getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("identity-cid.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("Hello"), text);
    }

    private static COSDictionary identityFont(PDDocument doc) throws Exception {
        byte[] program;
        try (InputStream in = PDType0Font.class.getResourceAsStream(FONT)) {
            program = in.readAllBytes();
        }
        hideTable(program, "cmap");
        hideTable(program, "post");
        COSStream file = doc.getDocument().createCOSStream();
        try (OutputStream out = file.createOutputStream()) {
            out.write(program);
        }
        COSDictionary descriptor = new COSDictionary();
        descriptor.setItem(COSName.TYPE, COSName.FONT_DESC);
        descriptor.setName(COSName.FONT_NAME, "SyntheticIdentity");
        descriptor.setInt(COSName.FLAGS, 32);
        descriptor.setItem(COSName.FONT_BBOX, numbers(-100, -300, 1200, 1000));
        descriptor.setInt(COSName.ASCENT, 800);
        descriptor.setInt(COSName.DESCENT, -200);
        descriptor.setInt(COSName.CAP_HEIGHT, 700);
        descriptor.setInt(COSName.STEM_V, 80);
        descriptor.setInt(COSName.ITALIC_ANGLE, 0);
        descriptor.setItem(COSName.FONT_FILE2, file);
        descriptor.setInt(COSName.LENGTH1, program.length);
        COSDictionary info = new COSDictionary();
        info.setString(COSName.REGISTRY, "Adobe");
        info.setString(COSName.ORDERING, "Identity");
        info.setInt(COSName.SUPPLEMENT, 0);
        byte[] cidToGid = new byte[(0x6F + 1) * 2];
        for (int code : new int[] {0x48, 0x65, 0x6C, 0x6F}) {
            cidToGid[code * 2] = (byte) (UNNAMED_GID >> 8);
            cidToGid[code * 2 + 1] = (byte) UNNAMED_GID;
        }
        COSStream gidMap = doc.getDocument().createCOSStream();
        try (OutputStream out = gidMap.createOutputStream()) {
            out.write(cidToGid);
        }
        COSDictionary cid = new COSDictionary();
        cid.setItem(COSName.TYPE, COSName.FONT);
        cid.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
        cid.setName(COSName.BASE_FONT, "SyntheticIdentity");
        cid.setItem(COSName.CIDSYSTEMINFO, info);
        cid.setItem(COSName.FONT_DESC, descriptor);
        cid.setItem(COSName.CID_TO_GID_MAP, gidMap);
        cid.setInt(COSName.DW, 600);
        COSArray descendants = new COSArray();
        descendants.add(cid);
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TYPE0);
        font.setName(COSName.BASE_FONT, "SyntheticIdentity");
        font.setItem(COSName.ENCODING, COSName.IDENTITY_H);
        font.setItem(COSName.DESCENDANT_FONTS, descendants);
        return font;
    }

    private static void hideTable(byte[] font, String tag) {
        int tables = (font[4] & 0xFF) << 8 | font[5] & 0xFF;
        byte[] name = tag.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            if (font[at] == name[0] && font[at + 1] == name[1] && font[at + 2] == name[2] && font[at + 3] == name[3]) {
                font[at] = 'x';
            }
        }
    }

    private static COSArray numbers(int... values) {
        COSArray array = new COSArray();
        for (int value : values) {
            array.add(COSInteger.get(value));
        }
        return array;
    }

    private int codeOf(PDType0Font font, char c) throws Exception {
        int code = 0;
        for (byte b : font.encode(String.valueOf(c))) {
            code = code << 8 | b & 0xFF;
        }
        return code;
    }

    private TextPosition position(PDType0Font font, int code) {
        return new TextPosition(
                0, 0, 0, new Matrix(), 10, 10, 12, 12, 3, null, new int[] {code}, font, 1f, 1);
    }
}
