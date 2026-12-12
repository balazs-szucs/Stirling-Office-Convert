package stirling.software.officeconvert.topdf.pdf;

import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;

/** One tagged-PDF structure element. */
public final class StructNode {

    /** Marked content: page and MCID. */
    public record Mcr(int page, int mcid) {}

    /** Annotation reference on this element. */
    public record Objr(int page, COSDictionary annotation) {}

    private final String type;

    private final String alt;

    private final List<Object> kids = new ArrayList<>();

    StructNode(String type, String alt) {
        this.type = type;
        this.alt = alt;
    }

    public String type() {
        return type;
    }

    public String alt() {
        return alt;
    }

    public List<Object> kids() {
        return List.copyOf(kids);
    }

    void addMcr(int page, int mcid) {
        kids.add(new Mcr(page, mcid));
    }

    void addObjr(int page, COSDictionary annotation) {
        kids.add(new Objr(page, annotation));
    }

    void addChild(StructNode child) {
        kids.add(child);
    }

    /** True if a kid was recorded. */
    boolean usable() {
        for (Object kid : kids) {
            if (kid instanceof StructNode child) {
                if (child.usable()) {
                    return true;
                }
            } else {
                return true;
            }
        }
        return false;
    }

    /** Annotation references in tree order. */
    void collectObjrs(List<Objr> out) {
        for (Object kid : kids) {
            if (kid instanceof Objr objr) {
                out.add(objr);
            } else if (kid instanceof StructNode child) {
                child.collectObjrs(out);
            }
        }
    }

}
