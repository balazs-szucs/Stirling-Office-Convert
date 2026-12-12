package stirling.software.officeconvert.extract;

import java.awt.geom.GeneralPath;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;

import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;

final class ClipPath {

    private static final int MAX_SEGMENTS = 5_000;

    private GeneralPath path = new GeneralPath();
    private int segments;
    private int pendingRule = -1;

    record Saved(GeneralPath path, int segments, int pendingRule) {}

    void reset() {
        path = new GeneralPath();
        segments = 0;
        pendingRule = -1;
    }

    // A nested stream (form, transparency group, appearance) starts a fresh
    // path and leaves the caller's unfinished path untouched, as pdf.js does
    // with clone({newPath: true}) for forms.
    Saved savePath() {
        Saved saved = new Saved(path, segments, pendingRule);
        reset();
        return saved;
    }

    void restorePath(Saved saved) {
        path = saved.path();
        segments = saved.segments();
        pendingRule = saved.pendingRule();
    }

    // Q drops a pending W: pdf.js clears pendingClip in restore(). The path
    // itself is not graphics state, so its segments stay.
    void dropPendingClip() {
        pendingRule = -1;
    }

    void moveTo(float x, float y) {
        path.moveTo(x, y);
        segments++;
    }

    void lineTo(float x, float y) {
        if (path.getCurrentPoint() == null) {
            path.moveTo(x, y);
        } else {
            path.lineTo(x, y);
        }
        segments++;
    }

    void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        if (path.getCurrentPoint() == null) {
            path.moveTo(x3, y3);
        } else {
            path.curveTo(x1, y1, x2, y2, x3, y3);
        }
        segments++;
    }

    void curveFromCurrent(float x2, float y2, float x3, float y3) {
        Point2D current = path.getCurrentPoint();
        if (current == null) {
            path.moveTo(x3, y3);
        } else {
            path.curveTo((float) current.getX(), (float) current.getY(), x2, y2, x3, y3);
        }
        segments++;
    }

    void rectangle(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3) {
        path.moveTo(x0, y0);
        path.lineTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.closePath();
        segments += 4;
    }

    void close() {
        if (path.getCurrentPoint() != null) {
            path.closePath();
        }
    }

    void clipOnEnd(int windingRule) {
        pendingRule = windingRule;
    }

    void end(PDGraphicsState state) {
        if (pendingRule >= 0 && segments > 0) {
            GeneralPath clip = segments > MAX_SEGMENTS ? new GeneralPath(path.getBounds2D()) : path;
            clip.setWindingRule(pendingRule == Path2D.WIND_EVEN_ODD ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
            state.intersectClippingPath(clip);
        }
        pendingRule = -1;
        path = new GeneralPath();
        segments = 0;
    }
}
