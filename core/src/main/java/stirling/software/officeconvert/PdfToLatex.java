package stirling.software.officeconvert;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.latex.LatexWriter;

public final class PdfToLatex {

    private PdfToLatex() {}

    public static void convert(Path pdf, Path latex, PdfToDocx.Options options) throws IOException {
        PdfToDocx.convert(pdf, latex, options,
                out -> new LatexWriter(out, options.pictures(), LatexWriter.Layout.SINGLE_FILE));
    }

    public static void convert(PDDocument doc, OutputStream out, PdfToDocx.Options options) throws IOException {
        PdfToDocx.convert(doc, out, options,
                o -> new LatexWriter(o, options.pictures(), LatexWriter.Layout.SINGLE_FILE));
    }

    /** ZIP package holding {@code document.tex} plus the referenced {@code images/pictureN.*} files. */
    public static void convertPackage(PDDocument doc, OutputStream zip, PdfToDocx.Options options) throws IOException {
        PdfToDocx.convert(doc, zip, options,
                o -> new LatexWriter(o, options.pictures(), LatexWriter.Layout.PACKAGE));
    }
}
