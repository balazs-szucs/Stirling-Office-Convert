package stirling.software.officeconvert.pdfa;

import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;

import stirling.software.officeconvert.extract.GuardedRenderer;
import stirling.software.officeconvert.extract.OperatorBudget;
import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.extract.RgbGroup;

final class FlattenRenderer extends GuardedRenderer {

    static final int MAX_PATH_SEGMENTS = 100_000;

    private boolean tooComplex;

    private boolean recursiveGroup;

    private Drawer drawer;

    FlattenRenderer(PDDocument doc) throws IOException {
        super(doc, "flattening transparency");
    }

    BufferedImage render(int page, float scale) throws IOException {
        tooComplex = false;
        recursiveGroup = false;
        drawer = null;
        BufferedImage image = draw(page, scale, ImageType.RGB);
        if (recursiveGroup) {
            throw new IOException("A transparency group or soft mask is recursive or nested too deeply");
        }
        if (tooComplex) {
            throw new IOException("a path has more than " + MAX_PATH_SEGMENTS + " segments, too many to draw");
        }
        if (drawer != null && drawer.leftOut()) {
            throw new IOException("the page has more content than can be drawn safely");
        }
        return image;
    }

    @Override
    protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
        drawer = new Drawer(parameters);
        return drawer;
    }

    private final class Drawer extends GuardedRenderer.Drawer {

        private final Set<COSStream> groups = Collections.newSetFromMap(new IdentityHashMap<>());

        private final Set<COSStream> masks = Collections.newSetFromMap(new IdentityHashMap<>());

        private int patterns;

        Drawer(PageDrawerParameters parameters) throws IOException {
            super(parameters, "flattening transparency");
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            PdfFiles.stopIfInterrupted();
            super.processOperator(operator, operands);
        }

        @Override
        public void showTransparencyGroup(PDTransparencyGroup form) throws IOException {
            enter(groups, form);
            try {
                super.showTransparencyGroup(RgbGroup.of(form));
            } finally {
                groups.remove(form.getCOSObject());
            }
        }

        @Override
        protected void processSoftMask(PDTransparencyGroup form) throws IOException {
            enter(masks, form);
            try {
                super.processSoftMask(form);
            } finally {
                masks.remove(form.getCOSObject());
            }
        }

        @Override
        protected java.awt.Paint getPaint(PDColor color) throws IOException {
            if (!(color.getColorSpace() instanceof PDPattern)) {
                return super.getPaint(color);
            }
            if (patterns >= OperatorBudget.MAX_PATTERN_DEPTH) {
                recursiveGroup = true;
                return java.awt.Color.BLACK;
            }
            patterns++;
            try {
                return super.getPaint(color);
            } finally {
                patterns--;
            }
        }

        private void enter(Set<COSStream> open, PDTransparencyGroup form) throws IOException {
            PdfFiles.stopIfInterrupted();
            if (groups.size() + masks.size() >= 64 || !open.add(form.getCOSObject())) {
                recursiveGroup = true;
                throw new IOException("A transparency group or soft mask is recursive or nested too deeply");
            }
        }

        @Override
        public void strokePath() throws IOException {
            if (drawable()) {
                super.strokePath();
            }
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            if (drawable()) {
                super.fillPath(windingRule);
            }
        }

        @Override
        public void fillAndStrokePath(int windingRule) throws IOException {
            if (drawable()) {
                super.fillAndStrokePath(windingRule);
            }
        }

        @Override
        public void endPath() {
            drawable();
            super.endPath();
        }

        private boolean drawable() {
            int n = 0;
            for (PathIterator it = getLinePath().getPathIterator(null); !it.isDone(); it.next()) {
                if (++n > MAX_PATH_SEGMENTS) {
                    tooComplex = true;
                    getLinePath().reset();
                    return false;
                }
            }
            return true;
        }
    }
}
