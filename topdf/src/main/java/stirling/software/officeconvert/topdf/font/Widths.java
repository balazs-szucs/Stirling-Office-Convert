package stirling.software.officeconvert.topdf.font;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** How wide a face is, as a percentage of a normal face's width: the CSS font-stretch scale. */
public final class Widths {

    private Widths() {}

    private record Suffix(String name, int percent) {}

    private static final List<Suffix> SUFFIXES = List.of(new Suffix("Ultra Condensed", 50),
            new Suffix("Extra Condensed", 63), new Suffix("Condensed", 75), new Suffix("Narrow", 75),
            new Suffix("Semi Condensed", 88), new Suffix("Semi Expanded", 113), new Suffix("Expanded", 125),
            new Suffix("Wide", 125), new Suffix("Extra Expanded", 150), new Suffix("Ultra Expanded", 200));

    /**
     * The percent a CSS font-stretch value asks for, or -1 when it is not a width at all.
     * stretch keyword or percentage). {@code normal}, {@code initial} and {@code unset} ask for 100.
     */
    public static int cssPercent(String v) {
        if (v == null) {
            return -1;
        }
        String t = v.strip().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return -1;
        }
        String first = t.split("\\s+")[0];
        return switch (first) {
            case "normal", "initial", "unset" -> 100;
            case "ultra-condensed" -> 50;
            case "extra-condensed" -> 63;
            case "condensed" -> 75;
            case "semi-condensed" -> 88;
            case "semi-expanded" -> 113;
            case "expanded" -> 125;
            case "extra-expanded" -> 150;
            case "ultra-expanded" -> 200;
            default -> percent(first);
        };
    }

    private static int percent(String t) {
        if (!t.endsWith("%")) {
            return -1;
        }
        try {
            float f = Float.parseFloat(t.substring(0, t.length() - 1));
            return Float.isFinite(f) && f > 0 ? Math.round(f) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The OS/2 usWidthClass (1..9) as a percent; 100 when the class names no width. */
    public static int ofWidthClass(int widthClass) {
        return switch (widthClass) {
            case 1 -> 50;
            case 2 -> 63;
            case 3 -> 75;
            case 4 -> 88;
            case 6 -> 113;
            case 7 -> 125;
            case 8 -> 150;
            case 9 -> 200;
            default -> 100;
        };
    }

    /** The OS/2 usWidthClass closest to a percent. */
    public static int widthClassOf(int percent) {
        if (percent <= 56) {
            return 1;
        }
        if (percent <= 69) {
            return 2;
        }
        if (percent <= 81) {
            return 3;
        }
        if (percent <= 94) {
            return 4;
        }
        if (percent <= 106) {
            return 5;
        }
        if (percent <= 119) {
            return 6;
        }
        if (percent <= 137) {
            return 7;
        }
        return percent <= 175 ? 8 : 9;
    }

    /** The width a family, subfamily or full name says in so many words; 100 when it names none. */
    public static int percentOfName(String... names) {
        StringBuilder b = new StringBuilder();
        for (String name : names) {
            if (name != null) {
                b.append(name.toLowerCase(Locale.ROOT)).append(' ');
            }
        }
        String n = b.toString().replaceAll("[^a-z]", "");
        if (n.contains("ultracondensed")) {
            return 50;
        }
        if (n.contains("extracondensed")) {
            return 63;
        }
        if (n.contains("semicondensed")) {
            return 88;
        }
        if (n.contains("condensed") || n.contains("narrow") || n.contains("compressed")) {
            return 75;
        }
        if (n.contains("ultraexpanded")) {
            return 200;
        }
        if (n.contains("extraexpanded")) {
            return 150;
        }
        if (n.contains("semiexpanded")) {
            return 113;
        }
        if (n.contains("expanded")) {
            return 125;
        }
        return 100;
    }

    /** A face's width: what its name says when that is not normal, else its OS/2 width class. */
    public static int percentOf(int widthClass, String... names) {
        int byName = percentOfName(names);
        return byName != 100 ? byName : ofWidthClass(widthClass);
    }

    /** Width words a family may carry as a separate family ("Arial Narrow"), closest to {@code percent} first. */
    public static List<String> suffixesFor(int percent) {
        List<Suffix> sorted = new ArrayList<>(SUFFIXES);
        sorted.sort(Comparator.comparingInt(s -> Math.abs(s.percent() - percent)));
        List<String> out = new ArrayList<>(sorted.size());
        for (Suffix s : sorted) {
            out.add(s.name());
        }
        return out;
    }
}
