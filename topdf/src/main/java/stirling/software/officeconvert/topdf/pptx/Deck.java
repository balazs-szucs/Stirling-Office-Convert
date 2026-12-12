package stirling.software.officeconvert.topdf.pptx;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.openxmlformats.schemas.drawingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.presentationml.x2006.main.CTPresentation;
import org.openxmlformats.schemas.presentationml.x2006.main.CTSlideSize;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.CloudFonts;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.Relationship;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.SlideNames;
import stirling.software.officeconvert.topdf.pdf.Units;

final class Deck {

    static final float DEFAULT_WIDTH = 720;

    static final float DEFAULT_HEIGHT = 540;

    private final RenderJob job;

    private final XMLSlideShow ppt;

    private final Pictures pictures;

    private final TextStyles styles;

    private final TableStyles tableStyles;

    private final Standins standins;

    private final float width;

    private final float height;

    private final int firstNumber;

    private final Map<String, Integer> slidePages = new HashMap<>();

    private final int visibleSlides;

    record Target(String uri, int page) {}

    Deck(RenderJob job, XMLSlideShow ppt) {
        this.job = job;
        this.ppt = ppt;
        this.pictures = new Pictures(job);
        this.styles = new TextStyles(this);
        this.tableStyles = new TableStyles(job);
        this.standins = new Standins(new CloudFonts(job.fonts()));
        PlaceholderOrder.fix(ppt);
        CTPresentation pres = ppt.getCTPresentation();
        CTSlideSize size = pres == null ? null : pres.getSldSz();
        float w = size == null ? DEFAULT_WIDTH : Units.emu(size.getCx());
        float h = size == null ? DEFAULT_HEIGHT : Units.emu(size.getCy());
        this.width = clamp(w, DEFAULT_WIDTH);
        this.height = clamp(h, DEFAULT_HEIGHT);
        int first = 1;
        if (pres != null && pres.isSetFirstSlideNum()) {
            first = pres.getFirstSlideNum();
        }
        this.firstNumber = first;
        int page = 0;
        for (XSLFSlide s : ppt.getSlides()) {
            try {
                if (!s.isHidden()) {
                    slidePages.put(s.getPackagePart().getPartName().getName(), page++);
                }
            } catch (RuntimeException e) {
                job.warn("A slide could not be listed for link targets: " + e.getMessage());
            }
        }
        this.visibleSlides = page;
    }

    int pageOfSlide(String part) {
        return part == null ? -1 : slidePages.getOrDefault(part, -1);
    }

    Target target(CTHyperlink h, String relsPart) throws IOException {
        if (h == null) {
            return null;
        }
        String id = h.getId();
        Relationship r = id == null || id.isBlank() ? null : pictures.relationship(relsPart, id);
        if (r != null && !r.external() && "slide".equalsIgnoreCase(r.typeName())) {
            int page = pageOfSlide(r.part());
            return page >= 0 ? new Target(null, page) : null;
        }
        String url = r == null ? null : ActiveContent.hyperlink(r);
        if (url != null) {
            return new Target(url, -1);
        }
        String action = h.getAction() == null ? "" : h.getAction().strip().toLowerCase(Locale.ROOT);
        if (action.contains("nextslide") || action.contains("previousslide")) {
            int here = pageOfSlide(relsPart);
            int page = here < 0 ? -1 : here + (action.contains("nextslide") ? 1 : -1);
            return page >= 0 && page < visibleSlides ? new Target(null, page) : null;
        }
        if (visibleSlides == 0) {
            return null;
        }
        if (action.contains("firstslide")) {
            return new Target(null, 0);
        }
        return action.contains("lastslide") ? new Target(null, visibleSlides - 1) : null;
    }

    private static void transparencyGroup(PDPage page) {
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.TYPE, COSName.GROUP);
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, COSName.DEVICERGB);
        page.getCOSObject().setItem(COSName.GROUP, group);
    }

    private static float clamp(float v, float fallback) {
        if (!(v > 0) || !Float.isFinite(v)) {
            return fallback;
        }
        return Math.max(1, Math.min(14_400, v));
    }

    RenderJob job() {
        return job;
    }

    XMLSlideShow ppt() {
        return ppt;
    }

    FontLibrary fonts() {
        return job.fonts();
    }

    Pictures pictures() {
        return pictures;
    }

    TextStyles styles() {
        return styles;
    }

    Standins standins() {
        return standins;
    }

    TableStyles tableStyles() {
        return tableStyles;
    }

    void render() throws IOException {
        List<XSLFSlide> slides = ppt.getSlides();
        SlideNames names = new SlideNames();
        for (int i = 0; i < slides.size(); i++) {
            job.checkpoint();
            XSLFSlide slide = slides.get(i);
            String name = names.name(title(slide), i + 1);
            if (slide.isHidden()) {
                continue;
            }
            float[] size = SlideSizes.of(slide, width, height);
            try (PdfCanvas canvas = job.newPage(size[0], size[1])) {
                job.output().outline(name, 1, canvas.pageIndex(), 0);
                transparencyGroup(canvas.page());
                new SlidePainter(this, canvas, slide, firstNumber + i).paint();
            }
        }
    }

    private static String title(XSLFSlide slide) {
        try {
            for (XSLFShape shape : slide.getShapes()) {
                if (shape instanceof XSLFTextShape t
                        && (t.getPlaceholder() == Placeholder.TITLE || t.getPlaceholder() == Placeholder.CENTERED_TITLE)) {
                    return t.getText();
                }
            }
            return slide.getXmlObject().getCSld().getName();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
