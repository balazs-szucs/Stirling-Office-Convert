package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class A11yTaggedMvpTest {

    @TempDir
    Path dir;

    private record Out(Path pdf, PDDocument doc, String content) {}

    private String html() throws IOException {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                img.setRGB(x, y, 0xFF0000);
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(img, "png", png);
        String data = "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray());
        return "<html lang=\"en\"><head><title>Tagged MVP</title></head><body style=\"background-color:#dddddd\">"
                + "<div>"
                + "<h1>Main Heading</h1>"
                + "<p style=\"border:2px solid #333333; background-color:#eeeeee\">Intro paragraph with an "
                + "<a href=\"https://example.com/page\">example link</a> inside it.</p>"
                + "<p><img src=\"" + data + "\" alt=\"A red square photograph\"></p>"
                + "</div></body></html>";
    }

    private Out convert(String name, boolean structuring) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html(), StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .structuring(structuring);
        OfficeToPdf.convert(in, out, options);
        PDDocument doc = Loader.loadPDF(out.toFile());
        return new Out(out, doc, contentOf(doc));
    }

    private static String contentOf(PDDocument doc) throws IOException {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            COSBase contents = doc.getPage(i).getCOSObject().getDictionaryObject(COSName.CONTENTS);
            if (contents instanceof COSStream stream) {
                content.append(decode(stream));
            } else if (contents instanceof COSArray array) {
                for (COSBase part : array) {
                    content.append(decode((COSStream) part));
                }
            }
        }
        return content.toString();
    }

    private static String decode(COSStream stream) throws IOException {
        try (InputStream in = stream.createInputStream()) {
            return new String(IOUtils.toByteArray(in), StandardCharsets.ISO_8859_1);
        }
    }

    private record Elem(String type, String alt, List<Object> kids) {}

    private static COSDictionary dict(COSBase base) {
        return base instanceof COSObject object ? (COSDictionary) object.getObject() : (COSDictionary) base;
    }

    private static COSDictionary dict(COSDictionary parent, String key) {
        COSBase base = parent.getDictionaryObject(COSName.getPDFName(key));
        return base == null ? null : dict(base);
    }

    private static List<Elem> tree(PDDocument doc) {
        COSDictionary root = dict(doc.getDocumentCatalog().getCOSObject(), "StructTreeRoot");
        assertNotNull(root, "StructTreeRoot");
        List<Elem> out = new ArrayList<>();
        for (COSBase kid : kids(root)) {
            out.add(elem(kid));
        }
        return out;
    }

    private static List<COSBase> kids(COSDictionary dict) {
        COSBase k = dict.getDictionaryObject(COSName.K);
        List<COSBase> out = new ArrayList<>();
        if (k instanceof COSArray array) {
            for (COSBase kid : array) {
                out.add(kid);
            }
        } else if (k != null) {
            out.add(k);
        }
        return out;
    }

    private static Elem elem(COSBase base) {
        COSDictionary dict = dict(base);
        List<Object> kids = new ArrayList<>();
        for (COSBase kid : kids(dict)) {
            COSDictionary child = kid instanceof COSDictionary || kid instanceof COSObject ? dict(kid) : null;
            if (child != null
                    && COSName.getPDFName("StructElem").equals(child.getCOSName(COSName.TYPE))) {
                kids.add(elem(child));
            } else {
                kids.add(kid);
            }
        }
        COSName type = dict.getCOSName(COSName.S);
        return new Elem(type == null ? null : type.getName(), dict.getString(COSName.getPDFName("Alt")), kids);
    }

    private static boolean hasType(List<?> elems, String type) {
        for (Object e : elems) {
            if (e instanceof Elem elem) {
                if (type.equals(elem.type()) || hasType(elem.kids(), type)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Elem find(List<?> elems, String type) {
        for (Object e : elems) {
            if (e instanceof Elem elem) {
                if (type.equals(elem.type())) {
                    return elem;
                }
                Elem found = find(elem.kids(), type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void structuringOnTagsHeadingsParagraphsLinksAndFigures() throws IOException {
        Out out = convert("tagged.html", true);
        try {
            PDDocument doc = out.doc();
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSDictionary markInfo = dict(catalog, "MarkInfo");
            assertNotNull(markInfo, "MarkInfo");
            assertTrue(markInfo.getBoolean(COSName.getPDFName("Marked"), false), catalog.toString());

            List<Elem> roots = tree(doc);
            assertEquals("H1", roots.get(0).type(), roots.toString());
            assertTrue(hasType(roots, "P"), roots.toString());

            Elem link = find(roots, "Link");
            assertNotNull(link, "Link element: " + roots);
            boolean objr = false;
            for (Object kid : link.kids()) {
                COSDictionary dict = kid instanceof COSDictionary || kid instanceof COSObject ? dict((COSBase) kid)
                        : null;
                if (dict != null && COSName.getPDFName("OBJR").equals(dict.getCOSName(COSName.TYPE))) {
                    COSDictionary annot = dict(dict, "Obj");
                    assertNotNull(annot, "OBJR Obj");
                    assertEquals("Link", annot.getCOSName(COSName.SUBTYPE).getName());
                    assertTrue(annot.containsKey(COSName.getPDFName("StructParent")), annot.toString());
                    objr = true;
                }
            }
            assertTrue(objr, "Link must carry an OBJR kid: " + link.kids());

            Elem figure = find(roots, "Figure");
            assertNotNull(figure, "Figure element: " + roots);
            assertEquals("A red square photograph", figure.alt());

            COSDictionary root = dict(catalog, "StructTreeRoot");
            COSDictionary parentTree = dict(root, "ParentTree");
            assertNotNull(parentTree, "ParentTree");
            assertNotNull(parentTree.getDictionaryObject(COSName.getPDFName("Nums")), "ParentTree Nums");
            assertNotNull(doc.getPage(0).getCOSObject().getDictionaryObject(
                    COSName.getPDFName("StructParents")), "page StructParents");

            assertTrue(out.content().contains("/MCID"), out.content());
            assertTrue(out.content().contains(" BDC"), out.content());
            assertTrue(out.content().contains("/Artifact BMC"), out.content());

            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Main Heading"), text);
            assertTrue(text.contains("example link"), text);
        } finally {
            out.doc().close();
        }
    }

    @Test
    void structuringOffLeavesTheDocumentUntagged() throws IOException {
        Out out = convert("untagged.html", false);
        try (PDDocument doc = out.doc()) {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            assertNull(dict(catalog, "StructTreeRoot"), "no StructTreeRoot while structuring is off");
            assertNull(dict(catalog, "MarkInfo"));
            assertFalse(out.content().contains("/MCID"), out.content());
            assertFalse(out.content().contains("/Artifact BMC"), out.content());
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Main Heading"), text);
            assertTrue(text.contains("example link"), text);
        }
    }
}
