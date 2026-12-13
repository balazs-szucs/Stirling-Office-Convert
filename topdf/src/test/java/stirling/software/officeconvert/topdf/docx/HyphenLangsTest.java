package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HyphenLangsTest {

    private static final String SETTINGS =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml";

    @TempDir
    Path dir;

    private int hyphenLines(String name, String lang, String text, boolean on) throws IOException {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            body.append("<w:p><w:pPr><w:jc w:val=\"both\"/></w:pPr><w:r><w:rPr><w:lang w:val=\"")
                    .append(lang).append("\"/></w:rPr><w:t>")
                    .append(DocxDoc.escape(text)).append("</w:t></w:r></w:p>");
        }
        String sect = "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\""
                + " w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/><w:cols"
                + " w:num=\"3\" w:space=\"360\"/></w:sectPr>";
        DocxDoc doc = new DocxDoc().body(body.toString()).section(sect);
        doc.part("settings.xml", "settings", SETTINGS, "<w:settings " + DocxDoc.NS + ">"
                + (on ? "<w:autoHyphenation/><w:hyphenationZone w:val=\"357\"/>" : "") + "</w:settings>");
        DocxDoc.Rendered r = DocxDoc.render(dir, name, doc.bytes());
        int count = 0;
        for (String line : r.text().split("\\R")) {
            if (line.strip().endsWith("-")) {
                count++;
            }
        }
        return count;
    }

    @Test
    void germanSpanishAndFrenchRunLanguagesHyphenateOnlyWhenEnabled() throws IOException {
        String german = "Die Bundesrepublik und die Bundesregierung tragen die Verantwortung für die"
                + " Dokumentation und unterscheiden den Wasserstoff außerordentlich von jedem Kindergarten";
        String spanish = "La administración extraordinaria y la documentación internacional de la"
                + " responsabilidad extraordinariamente característica superan cualquier administración";
        String french = "documentation administration responsabilité extraordinaire internationale"
                + " extraordinairement administration documentation responsabilité";
        assertEquals(0, hyphenLines("de-off", "de-DE", german, false));
        assertTrue(hyphenLines("de-on", "de-DE", german, true) > 3);
        assertEquals(0, hyphenLines("es-off", "es-ES", spanish, false));
        assertTrue(hyphenLines("es-on", "es-ES", spanish, true) > 3);
        assertEquals(0, hyphenLines("fr-off", "fr-FR", french, false));
        assertTrue(hyphenLines("fr-on", "fr-FR", french, true) > 3);
        assertEquals(0, hyphenLines("it-on", "it-IT", german, true));
    }

    @Test
    void synthFixtureHyphenatesInAllThreeLanguages() throws IOException {
        byte[] docx;
        try (var in = HyphenLangsTest.class.getResourceAsStream("/synth/hyphen-langs/input.docx")) {
            assertTrue(in != null, "synth fixture input.docx on the test classpath");
            docx = in.readAllBytes();
        }
        DocxDoc.Rendered r = DocxDoc.render(dir, "synth-hyphen-langs", docx);
        String text = r.text();
        long hyphenLines = text.lines().filter(line -> line.strip().endsWith("-")).count();
        assertTrue(text.contains("Bun-"), text);
        assertTrue(text.contains("extraordinaria-"), text);
        assertTrue(text.contains("res-"), text);
        assertTrue(hyphenLines >= 10, "hyphenated lines " + hyphenLines + " in\n" + text);
    }
}
