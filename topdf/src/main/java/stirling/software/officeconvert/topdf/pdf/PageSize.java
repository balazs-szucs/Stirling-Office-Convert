package stirling.software.officeconvert.topdf.pdf;

import java.util.Locale;
import java.util.Objects;

public record PageSize(float width, float height) {

    public static final float MAX_SIDE = 14_400f;

    public static final PageSize LETTER = new PageSize(612, 792);

    public static final PageSize LEGAL = new PageSize(612, 1008);

    public static final PageSize TABLOID = new PageSize(792, 1224);

    public static final PageSize EXECUTIVE = new PageSize(522, 756);

    public static final PageSize A3 = new PageSize(841.89f, 1190.55f);

    public static final PageSize A4 = new PageSize(595.28f, 841.89f);

    public static final PageSize A5 = new PageSize(419.53f, 595.28f);

    public PageSize {
        if (!(width >= 1 && width <= MAX_SIDE && height >= 1 && height <= MAX_SIDE)) {
            throw new IllegalArgumentException("A page side must be 1 to " + MAX_SIDE + " pt, was " + width + "x" + height);
        }
    }

    public boolean landscape() {
        return width > height;
    }

    public PageSize toLandscape() {
        return width >= height ? this : new PageSize(height, width);
    }

    public PageSize toPortrait() {
        return height >= width ? this : new PageSize(height, width);
    }

    /** A named size ({@code a4}, {@code letter} or {@code a5}) or a custom {@code <width>x<height>}, each side in
     * points unless it ends in {@code mm}, {@code cm} or {@code in}: {@code 210x297mm} is A4, the unit given once
     * applying to both sides. Case and spaces do not matter. A landscape size is its width by height,
     * {@code 297x210mm}. */
    public static PageSize parse(String spec) {
        Objects.requireNonNull(spec, "spec");
        String s = spec.strip().toLowerCase(Locale.ROOT);
        switch (s) {
            case "a4" -> {
                return A4;
            }
            case "letter" -> {
                return LETTER;
            }
            case "a5" -> {
                return A5;
            }
            default -> {
            }
        }
        String[] dims = s.split("x", -1);
        if (dims.length != 2) {
            throw bad(spec);
        }
        try {
            Dim w = dimension(dims[0], spec);
            Dim h = dimension(dims[1], spec);
            float width = (float) (w.value() * (w.unit() ? w.factor() : h.factor()));
            float height = (float) (h.value() * (h.unit() ? h.factor() : w.factor()));
            return new PageSize(width, height);
        } catch (IllegalArgumentException e) {
            throw bad(spec, e);
        }
    }

    private record Dim(double value, double factor, boolean unit) {}

    private static IllegalArgumentException bad(String spec) {
        return bad(spec, null);
    }

    private static IllegalArgumentException bad(String spec, Throwable cause) {
        String message = "A paper size is a4, letter, a5 or <width>x<height> in pt, mm, cm or in, was '" + spec + "'";
        return cause == null ? new IllegalArgumentException(message) : new IllegalArgumentException(message, cause);
    }

    private static Dim dimension(String dim, String spec) {
        String num = dim.strip();
        double factor = 1;
        boolean unit = false;
        if (num.endsWith("mm")) {
            factor = 72.0 / 25.4;
            num = num.substring(0, num.length() - 2);
            unit = true;
        } else if (num.endsWith("cm")) {
            factor = 72.0 / 2.54;
            num = num.substring(0, num.length() - 2);
            unit = true;
        } else if (num.endsWith("in")) {
            factor = 72;
            num = num.substring(0, num.length() - 2);
            unit = true;
        } else if (num.endsWith("pt")) {
            num = num.substring(0, num.length() - 2);
            unit = true;
        }
        try {
            double v = Double.parseDouble(num.strip());
            if (!Double.isFinite(v) || v <= 0) {
                throw new NumberFormatException();
            }
            return new Dim(v, factor, unit);
        } catch (NumberFormatException e) {
            throw bad(spec, e);
        }
    }
}
