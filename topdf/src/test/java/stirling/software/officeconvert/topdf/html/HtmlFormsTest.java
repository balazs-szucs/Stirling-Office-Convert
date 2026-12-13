package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.topdf.OfficeToPdf;

class HtmlFormsTest {

    @TempDir
    Path dir;

    private Path convert(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("form.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("form.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    private static String page(String body) {
        return "<!DOCTYPE html><html><head><meta charset=utf-8><style>body{font-family:Arial;font-size:11pt}</style>"
                + "</head><body><form>" + body + "</form></body></html>";
    }

    @Test
    void controlsBecomeFieldsOfTheirKindWithTheirValues() throws IOException {
        Path pdf = convert(page("""
                <label>Name <input name=name value="Sam Taylor" maxlength=20 required></label>
                <input type=email name=mail placeholder="you@example.com">
                <input type=password name=pw value=secret>
                <textarea name=note>First line
                Second line</textarea>
                <select name=country><option>UK</option><option value=ie selected>Ireland</option></select>
                <select name=extras multiple><option selected>Wifi</option><option>Parking</option><option selected>Breakfast</option></select>
                <input type=checkbox name=news checked> <input type=checkbox name=terms value=agreed>
                <input type=radio name=plan value=annual> <input type=radio name=plan value=monthly checked>
                <input name=ref value=R-1 readonly> <input name=old value=x disabled>
                <input type=hidden name=secret value=h>
                """));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertNotNull(form);
            PDTextField name = assertInstanceOf(PDTextField.class, form.getField("name"));
            assertEquals("Sam Taylor", name.getValue());
            assertEquals(20, name.getMaxLen());
            assertTrue(name.isRequired());
            assertEquals("Name", name.getAlternateFieldName());
            PDTextField mail = assertInstanceOf(PDTextField.class, form.getField("mail"));
            assertEquals("", mail.getValue());
            assertTrue(appearanceText(mail).contains("you@example.com"), "the placeholder is shown, not filled in");
            assertTrue(assertInstanceOf(PDTextField.class, form.getField("pw")).isPassword());
            assertFalse(appearanceText(form.getField("pw")).contains("secret"));
            PDTextField note = assertInstanceOf(PDTextField.class, form.getField("note"));
            assertTrue(note.isMultiline());
            assertEquals("First line\nSecond line", note.getValue());
            PDComboBox country = assertInstanceOf(PDComboBox.class, form.getField("country"));
            assertEquals(List.of("UK", "ie"), country.getOptionsExportValues());
            assertEquals(List.of("UK", "Ireland"), country.getOptionsDisplayValues());
            assertEquals(List.of("ie"), country.getValue());
            PDListBox extras = assertInstanceOf(PDListBox.class, form.getField("extras"));
            assertTrue(extras.isMultiSelect());
            assertEquals(List.of("Wifi", "Breakfast"), extras.getValue());
            assertEquals("on", assertInstanceOf(PDCheckBox.class, form.getField("news")).getValue());
            PDCheckBox terms = assertInstanceOf(PDCheckBox.class, form.getField("terms"));
            assertFalse(terms.isChecked());
            assertEquals("agreed", terms.getOnValue());
            PDRadioButton plan = assertInstanceOf(PDRadioButton.class, form.getField("plan"));
            assertEquals(2, plan.getWidgets().size());
            assertEquals("monthly", plan.getValue());
            assertEquals(java.util.Set.of("annual", "monthly"), plan.getOnValues());
            assertTrue(form.getField("ref").isReadOnly());
            assertTrue(form.getField("old").isReadOnly());
            assertNull(form.getField("secret"));
            int widgets = 0;
            for (PDField f : form.getFieldTree()) {
                for (PDAnnotationWidget w : f.getWidgets()) {
                    assertNotNull(w.getAppearance(), f.getFullyQualifiedName() + " shows without regenerating");
                    assertNotNull(w.getPage());
                    widgets++;
                }
            }
            assertEquals(12, widgets);
            assertEquals(widgets, doc.getPage(0).getAnnotations().size());
        }
    }

    @Test
    void valuesAreDrawnInTheFieldsNotUnderThem() throws IOException {
        Path pdf = convert(page("<p>Name <input name=name value=Zebedee></p><p><button>Send it</button></p>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Name") && text.contains("Send it"), text);
            assertFalse(text.contains("Zebedee"), "a value drawn on the page would show through an edited field");
            assertTrue(appearanceText(doc.getDocumentCatalog().getAcroForm().getField("name")).contains("Zebedee"));
            assertEquals(1, doc.getDocumentCatalog().getAcroForm().getFields().size(), "a button is drawn, not a field");
        }
    }

    @Test
    void filledInFieldsKeepTheirNewValues() throws IOException {
        Path pdf = convert(page("""
                <input name=name value=Before> <select name=size><option>S</option><option>M</option></select>
                <input type=checkbox name=ok> <input type=radio name=r value=a checked><input type=radio name=r value=b>
                """));
        Path filled = dir.resolve("filled.pdf");
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            form.getField("name").setValue("After");
            form.getField("size").setValue("M");
            ((PDCheckBox) form.getField("ok")).check();
            form.getField("r").setValue("b");
            doc.save(filled.toFile());
        }
        try (PDDocument doc = Loader.loadPDF(filled.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            PDField name = form.getField("name");
            assertEquals("After", name.getValueAsString());
            String shown = appearanceText(name);
            assertTrue(shown.contains("After") && !shown.contains("Before"), shown);
            assertEquals(List.of("M"), ((PDComboBox) form.getField("size")).getValue());
            assertTrue(((PDCheckBox) form.getField("ok")).isChecked());
            assertEquals("b", ((PDRadioButton) form.getField("r")).getValue());
        }
    }

    @Test
    void dottedNamesNestAndRepeatedNamesStayApart() throws IOException {
        Path pdf = convert(page("""
                <input name=user.first value=Ann> <input name=user.last value=Lee>
                <input name=dup value=one> <input name=dup value=two> <input value=unnamed>
                """));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertEquals("Ann", form.getField("user.first").getValueAsString());
            assertEquals("Lee", form.getField("user.last").getValueAsString());
            assertEquals("one", form.getField("dup").getValueAsString());
            assertEquals("two", form.getField("dup_2").getValueAsString());
            assertEquals("unnamed", form.getField("unnamed-1").getValueAsString());
        }
    }

    @Test
    void aRadioGroupCheckedTwiceShowsOnlyTheLastChecked() throws IOException {
        Path pdf = convert(page("<input type=radio name=r value=a checked><input type=radio name=r value=b checked>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDRadioButton r = (PDRadioButton) doc.getDocumentCatalog().getAcroForm().getField("r");
            assertEquals("b", r.getValue());
            assertEquals(List.of("Off", "b"),
                    r.getWidgets().stream().map(w -> w.getAppearanceState().getName()).toList());
        }
    }

    @Test
    void aPasswordIsNotStoredInTheFile() throws IOException {
        String html = page("<input type=password name=pw value=hunter2> <input type=password name=empty placeholder=Pin>");
        Path pdf = convert(html);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertEquals("", form.getField("pw").getValueAsString());
            assertFalse(appearanceText(form.getField("pw")).contains("hunter2"));
            assertTrue(appearanceText(form.getField("empty")).contains("Pin"));
        }
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(Files.writeString(dir.resolve("pw.html"), html, StandardCharsets.UTF_8), docx);
        assertFalse(new String(docx.toByteArray(), StandardCharsets.ISO_8859_1).contains("hunter2"));
        assertFalse(part(docx.toByteArray(), "word/document.xml").contains("hunter2"));
    }

    @Test
    void aLongListOfOptionsInAnyScriptStaysAField() throws IOException {
        StringBuilder options = new StringBuilder();
        for (int i = 0; i < 1500; i++) {
            options.append("<option>").append("\u6f22\u5b57\u30c6\u30b9\u30c8".repeat(6)).append(i).append("</option>");
        }
        Path pdf = convert(page("<select name=s>" + options + "</select>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertNotNull(form);
            assertEquals(1500, ((PDComboBox) form.getField("s")).getOptions().size());
        }
    }

    @Test
    void aDeeplyDottedNameStillConverts() throws IOException {
        Path pdf = convert(page("<input name='" + "a.".repeat(20_000) + "b' value=x>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            long fields = java.util.stream.StreamSupport.stream(form.getFieldTree().spliterator(), false).count();
            assertTrue(fields <= 64, fields + " fields");
            assertEquals(1, doc.getPage(0).getAnnotations().size());
        }
    }

    @Test
    void aPageWithoutControlsHasNoForm() throws IOException {
        Path pdf = convert(page("<p>Just text, <b>bold</b> and a <a href='https://example.com'>link</a>.</p>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertNull(doc.getDocumentCatalog().getAcroForm());
            assertFalse(doc.getDocumentCatalog().getCOSObject().containsKey("AcroForm"));
        }
    }

    @Test
    void theWordPackageHoldsTheControlsAsContentControls() throws IOException {
        Path in = Files.writeString(dir.resolve("form.html"), page("""
                <input name=a value=x> <select name=s><option>One</option></select> <input type=checkbox name=c checked>
                """), StandardCharsets.UTF_8);
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(in, docx);
        String xml = part(docx.toByteArray(), "word/document.xml");
        assertTrue(xml.contains("<w:text/>"), xml);
        assertTrue(xml.contains("<w:dropDownList><w:listItem w:displayText=\"One\" w:value=\"One\"/>"), xml);
        assertTrue(xml.contains("<w14:checked w14:val=\"1\"/>"), xml);
        assertEquals(3, xml.split("<wp:inline ", -1).length - 1);
    }

    @Test
    void aTextareaDropsOneLeadingNewlineLikeABrowser() throws IOException {
        // One newline right after <textarea> (or a CRLF there) is not part of
        // the value; a second newline is a real blank first line.
        Path pdf = convert(page("<textarea name=lead>\nLeadingNL</textarea>"
                + "<textarea name=blank>\n\nAfterBlank</textarea>"
                + "<textarea name=crlf>\r\nCrlfLead</textarea>"
                + "<textarea name=only>\n</textarea>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertEquals("LeadingNL", form.getField("lead").getValueAsString());
            assertEquals("\nAfterBlank", form.getField("blank").getValueAsString());
            assertEquals("CrlfLead", form.getField("crlf").getValueAsString());
            assertEquals("", form.getField("only").getValueAsString());
        }
    }

    @Test
    void aSelectSizedOverOneIsAListBoxNotAMenulist() throws IOException {
        Path pdf = convert(page("""
                <select name=sized size=3><option>Size1</option><option selected>Size2</option><option>Size3</option><option>Size4</option></select>
                <select name=multi2 multiple size=2><option selected>MS1</option><option>MS2</option><option selected>MS3</option></select>
                <select name=plain><option>One</option><option>Two</option></select>
                """));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            PDListBox sized = assertInstanceOf(PDListBox.class, form.getField("sized"));
            assertEquals(List.of("Size2"), sized.getValue());
            PDListBox multi2 = assertInstanceOf(PDListBox.class, form.getField("multi2"));
            assertEquals(List.of("MS1", "MS3"), multi2.getValue());
            assertInstanceOf(PDComboBox.class, form.getField("plain"));
            float sizedH = sized.getWidgets().get(0).getRectangle().getHeight();
            float multiH = multi2.getWidgets().get(0).getRectangle().getHeight();
            assertTrue(sizedH > multiH + 8, "three rows are taller than two: " + sizedH + " vs " + multiH);
            String shown = appearanceText(sized);
            assertTrue(shown.contains("Size1") && shown.contains("Size2") && shown.contains("Size3"), shown);
        }
    }

    @Test
    void aSelectIsWhiteSquareAndFitToItsOptions() throws IOException {
        // Blink paints selects on Field white with square corners, sized to
        // the widest option (plus the arrow); buttons sit on ButtonFace.
        // A textarea defaults to 20 cols by 2 rows.
        String html = page("""
                <select name=country><option>UK</option><option selected>Ireland</option><option>France</option></select>
                <select name=empty></select>
                <textarea name=note>Some text</textarea>
                <button>Go</button>
                """);
        List<Inline.FormControl> controls = new java.util.ArrayList<>();
        HtmlTablesTest.Blocks sink = new HtmlTablesTest.Blocks();
        HtmlDocument.write(Files.writeString(dir.resolve("select.html"), html, StandardCharsets.UTF_8), sink);
        for (Block b : sink.blocks) {
            if (b instanceof Paragraph p) {
                for (Inline inline : p.inlines) {
                    if (inline instanceof Inline.FormControl fc) {
                        controls.add(fc);
                    }
                }
            }
        }
        Inline.FormControl country = controls.stream()
                .filter(fc -> fc.field() != null && fc.field().name().equals("country")).findFirst().orElseThrow();
        assertEquals(0xFFFFFF, country.fillRgb(), "a select sits on Field white, not lightgrey");
        assertEquals(0f, country.radius(), "a select has square corners");
        assertTrue(country.width() < 120f && country.width() > 30f,
                "a menulist fits its widest option: " + country.width());
        Inline.FormControl empty = controls.stream()
                .filter(fc -> fc.field() != null && fc.field().name().equals("empty")).findFirst().orElseThrow();
        assertTrue(empty.width() < 60f, "an empty select is just its arrow box: " + empty.width());
        Inline.FormControl note = controls.stream()
                .filter(fc -> fc.field() != null && fc.field().name().equals("note")).findFirst().orElseThrow();
        assertTrue(note.width() < 150f, "a textarea defaults to 20 cols, not 20em: " + note.width());
        assertTrue(note.height() < 32f, "a textarea defaults to 2 rows: " + note.height());
        Inline.FormControl button = controls.stream().filter(fc -> fc.field() == null).findFirst().orElseThrow();
        assertEquals(0xEFEFEF, button.fillRgb(), "a button sits on ButtonFace, not lightgrey");
    }

    @Test
    void aCheckedRadioPaintsAnInsetDot() throws IOException {
        // The checked appearance is a dot inside the ring (Chrome insets it
        // to about 60% of the ring), not a disc reaching the widget edges.
        Path pdf = convert(page("<input type=radio name=r value=a> <input type=radio name=r value=b checked>"));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDRadioButton r = assertInstanceOf(PDRadioButton.class,
                    doc.getDocumentCatalog().getAcroForm().getField("r"));
            PDAnnotationWidget on = r.getWidgets().stream()
                    .filter(w -> !"Off".equals(w.getAppearanceState().getName())).findFirst().orElseThrow();
            PDAppearanceStream ap = on.getNormalAppearanceStream();
            assertNotNull(ap);
            String ops;
            try (InputStream s = ap.getContentStream().createInputStream()) {
                ops = new String(s.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            float width = on.getRectangle().getWidth();
            float widest = 0;
            for (String token : ops.split("\\s+")) {
                try {
                    widest = Math.max(widest, Float.parseFloat(token));
                } catch (NumberFormatException ignored) {
                    // operators and colour keywords are not coordinates
                }
            }
            assertTrue(widest < width * 0.95f, "the dot stops short of the edges: " + widest + " of " + width);
            assertTrue(widest > width * 0.6f, "the dot is still plainly there: " + widest + " of " + width);
        }
    }

    @Test
    void synthHtmlFormsTrioKeepsValuesCheckedStatesAndButtonLabels() throws Exception {
        Path in = Path.of(getClass().getResource("/synth/html-forms/input.html").toURI());
        assertTrue(Files.exists(Path.of(getClass().getResource("/synth/html-forms/README.txt").toURI())),
                "the trio README sits beside its input");
        assertTrue(Files.exists(Path.of(getClass().getResource("/synth/html-forms/output.pdf").toURI())),
                "the trio output.pdf snapshot is present");
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            assertNotNull(form);
            assertEquals("Sam Taylor", form.getField("fd-text").getValueAsString());
            assertTrue(appearanceText(form.getField("fd-placeholder")).contains("you@example.com"));
            assertTrue(assertInstanceOf(PDCheckBox.class, form.getField("fd-check-on")).isChecked());
            assertFalse(assertInstanceOf(PDCheckBox.class, form.getField("fd-check-off")).isChecked());
            assertTrue(assertInstanceOf(PDCheckBox.class, form.getField("fd-check-falseattr")).isChecked(),
                    "the checked attribute counts by presence, even checked=false");
            assertEquals("monthly", assertInstanceOf(PDRadioButton.class, form.getField("fd-plan")).getValue());
            assertEquals("b", assertInstanceOf(PDRadioButton.class, form.getField("fd-twice")).getValue(),
                    "of two checked radios only the last stays checked");
            PDComboBox chosen = assertInstanceOf(PDComboBox.class, form.getField("fd-select-chosen"));
            assertEquals(List.of("Alpha", "beta", "Gamma"), chosen.getOptionsExportValues());
            assertEquals(List.of("Alpha", "Beta label", "Gamma"), chosen.getOptionsDisplayValues());
            assertEquals(List.of("beta"), chosen.getValue());
            assertEquals(List.of("Alpha"),
                    assertInstanceOf(PDComboBox.class, form.getField("fd-select-default")).getValue(),
                    "with nothing selected the first option is shown");
            assertEquals(List.of("va"),
                    assertInstanceOf(PDComboBox.class, form.getField("fd-select-label")).getValue());
            assertNotNull(form.getField("fd-select-empty"));
            assertEquals(List.of("Size2"),
                    assertInstanceOf(PDListBox.class, form.getField("fd-select-size")).getValue());
            assertEquals(List.of("Multi1", "Multi3"),
                    assertInstanceOf(PDListBox.class, form.getField("fd-select-multi")).getValue());
            assertEquals("LeadingNL", form.getField("fd-ta-leading").getValueAsString());
            assertEquals("\nAfterBlank", form.getField("fd-ta-blank").getValueAsString());
            assertEquals("LineOne\nLineTwo\nLineFour", form.getField("fd-ta-lines").getValueAsString());
            assertTrue(appearanceText(form.getField("fd-ta-placeholder")).contains("TA placeholder"));
            String text = new PDFTextStripper().getText(doc);
            for (String label : new String[] {"Submit", "GoNow", "Reset", "BtnVal", "Bold", "ElemBtn"}) {
                assertTrue(text.contains(label), "button label drawn on the page: " + label + " in " + text);
            }
        }
    }

    private static String part(byte[] zip, String name) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IOException(name + " is missing");
    }

    private static String appearanceText(PDField field) throws IOException {
        PDAppearanceStream ap = field.getWidgets().get(0).getNormalAppearanceStream();
        assertNotNull(ap);
        try (PDDocument one = new PDDocument()) {
            org.apache.pdfbox.pdmodel.PDPage page = new org.apache.pdfbox.pdmodel.PDPage(
                    new org.apache.pdfbox.pdmodel.common.PDRectangle(ap.getBBox().getWidth() + 10,
                            ap.getBBox().getHeight() + 10));
            one.addPage(page);
            try (var cs = new org.apache.pdfbox.pdmodel.PDPageContentStream(one, page)) {
                cs.drawForm(ap);
            }
            String text = new PDFTextStripper().getText(one);
            try (InputStream s = ap.getContentStream().createInputStream()) {
                return text + new String(s.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
        }
    }
}
