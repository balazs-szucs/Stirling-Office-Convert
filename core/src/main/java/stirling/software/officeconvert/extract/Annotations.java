package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;

final class Annotations {

    private static final Log LOG = LogFactory.getLog(Annotations.class);

    private Annotations() {}

    static void show(PDFStreamEngine engine, PDPage page, OptionalContent layers) throws IOException {
        for (PDAnnotation a : shown(page, layers)) {
            try {
                engine.showAnnotation(a);
            } catch (IOException | RuntimeException e) {
                BrokenOperators.brokenStream(e instanceof IOException io ? io : new IOException(e));
            }
        }
    }

    static boolean any(PDPage page) {
        return page.getCOSObject().getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots && annots.size() > 0;
    }

    // Document outputs (DOCX, EPUB and the rest of the DocSink formats) draw an annotation's appearance,
    // if any, as page artwork, but they cannot carry the sound or movie file it plays: name what is left
    // out, by subtype and page, instead of dropping it silently. Shown annotations only, as in shown():
    // a hidden, no-view or layer-hidden annotation never reaches the reader, so it is not warned about.
    // Other media subtypes (RichMedia, 3D, Screen) are a different loss and are not named here.
    static void leftOutMedia(PDPage page, int pageNumber, OptionalContent layers) throws IOException {
        int sound = 0;
        int movie = 0;
        try {
            int seen = 0;
            for (PDAnnotation a : page.getAnnotations()) {
                if (++seen % 4096 == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                if (a.isHidden() || a.isNoView()
                        || layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    continue;
                }
                if ("Sound".equals(a.getSubtype())) {
                    sound++;
                } else if ("Movie".equals(a.getSubtype())) {
                    movie++;
                }
            }
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return;
        }
        if (sound > 0) {
            Warnings.leftOut(LOG, media(sound, "Sound", "sound", pageNumber));
        }
        if (movie > 0) {
            Warnings.leftOut(LOG, media(movie, "Movie", "a movie", pageNumber));
        }
    }

    private static String media(int count, String subtype, String carried, int pageNumber) {
        return count == 1
                ? subtype + " annotation on page " + pageNumber + " left out: this output cannot carry " + carried
                : count + " " + subtype + " annotations on page " + pageNumber + " left out: this output cannot carry "
                        + carried;
    }

    private static List<PDAnnotation> shown(PDPage page, OptionalContent layers) {
        List<PDAnnotation> out = new ArrayList<>();
        try {
            for (PDAnnotation a : page.getAnnotations()) {
                if (!(a instanceof PDAnnotationLink) && !(a instanceof PDAnnotationPopup) && !a.isHidden() && !a.isNoView()
                        && !layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    out.add(a);
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }
}
