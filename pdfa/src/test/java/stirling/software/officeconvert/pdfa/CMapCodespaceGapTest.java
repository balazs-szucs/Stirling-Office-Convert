package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A shown code that falls in a gap of the original CMap's codespace (here a surrogate code, D83C,
 * excluded by the <0000>-<D7FF> / <E000>-<FFFF> ranges) is remapped off CID 0 by flatten(), but
 * flatten() wrote the original ranges unchanged, so the new entry stayed unreachable: readers
 * segment by codespace and resolved the code to CID 0 (.notdef) again (veraPDF 6.2.11.8-1).
 */
class CMapCodespaceGapTest {

    @TempDir Path dir;

    @Test
    void gapCodeEntryIsCoveredByCodespace() throws Exception {
        Path in = dir.resolve("gap-in.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage();
            page.setResources(new org.apache.pdfbox.pdmodel.PDResources());
            d.addPage(page);
            PDType0Font f = PDType0Font.load(d, Samples.liberation(), false);
            COSStream cmap = d.getDocument().createCOSStream();
            String text = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n"
                    + "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> def\n"
                    + "/CMapName /GapTest def /CMapType 1 def\n"
                    + "2 begincodespacerange <0000> <D7FF> <E000> <FFFF> endcodespacerange\n"
                    + "2 begincidrange <0000> <D7FF> 0 <E000> <FFFF> 57344 endcidrange\n"
                    + "endcmap CMapName currentdict /CMap defineresource pop end end";
            try (OutputStream o = cmap.createOutputStream()) {
                o.write(text.getBytes(StandardCharsets.US_ASCII));
            }
            f.getCOSObject().setItem(COSName.ENCODING, cmap);
            page.getResources().put(COSName.getPDFName("F1"), f);
            COSStream content = d.getDocument().createCOSStream();
            try (OutputStream o = content.createOutputStream()) {
                o.write("BT /F1 24 Tf 50 780 Td <0041D83C0042> Tj ET".getBytes(StandardCharsets.US_ASCII));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            try (OutputStream o = Files.newOutputStream(in)) {
                d.save(o);
            }
        }
        Path out = dir.resolve("gap-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDType0Font found = null;
            for (COSName n : d.getPage(0).getResources().getFontNames()) {
                PDFont f = d.getPage(0).getResources().getFont(n);
                if (f instanceof PDType0Font tf) {
                    found = tf;
                }
            }
            PDType0Font t0 = found;
            COSStream enc = (COSStream) t0.getCOSObject().getDictionaryObject(COSName.ENCODING);
            String cmap = new String(StreamFixer.read(enc), StandardCharsets.ISO_8859_1);
            List<int[]> spaces = new ArrayList<>();
            Matcher sm = Pattern.compile("begincodespacerange(.*?)endcodespacerange", Pattern.DOTALL)
                    .matcher(cmap);
            while (sm.find()) {
                Matcher m = Pattern.compile("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>").matcher(sm.group(1));
                while (m.find()) {
                    spaces.add(new int[] {Integer.parseInt(m.group(1), 16),
                            Integer.parseInt(m.group(2), 16), m.group(1).length() / 2});
                }
            }
            List<Integer> entries = new ArrayList<>();
            Matcher cm = Pattern.compile("begincidchar(.*?)endcidchar", Pattern.DOTALL).matcher(cmap);
            while (cm.find()) {
                Matcher m = Pattern.compile("<([0-9A-Fa-f]+)>\\s+(\\d+)").matcher(cm.group(1));
                while (m.find()) {
                    int code = Integer.parseInt(m.group(1), 16);
                    int len = m.group(1).length() / 2;
                    entries.add(code);
                    boolean covered = spaces.stream()
                            .anyMatch(sp -> sp[2] == len && code >= sp[0] && code <= sp[1]);
                    assertTrue(covered, "cidchar entry <" + m.group(1)
                            + "> is outside every codespace range in: " + cmap);
                }
            }
            assertTrue(entries.contains(0xD83C), "expected the gap code to be remapped, entries=" + entries);
            assertEquals(0, entries.stream().mapToInt(c -> t0.codeToCID(c)).filter(c -> c == 0).count(),
                    "no shown code may still resolve to CID 0");
        }
    }
}
