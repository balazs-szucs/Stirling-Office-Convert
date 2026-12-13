package stirling.software.officeconvert.topdf.field;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

public final class DatePicture {

    public static final int MAX_PICTURE = 256;

    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"};

    private static final String[] DAYS = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
        "Sunday"};

    private DatePicture() {}

    public static boolean dated(String kind) {
        return switch (kind) {
            case "DATE", "TIME", "CREATEDATE", "SAVEDATE", "PRINTDATE" -> true;
            default -> false;
        };
    }

    public static String text(String kind, List<String> args, int[] t) {
        return text(kind, args, t, null);
    }

    public static String text(String kind, List<String> args, int[] t, String lang) {
        if (!valid(t)) {
            return null;
        }
        String picture = switchValue(args, "\\@");
        if (picture == null) {
            picture = switch (kind) {
                case "DATE" -> "M/d/yyyy";
                case "TIME" -> "h:mm AM/PM";
                default -> "M/d/yyyy h:mm:ss AM/PM";
            };
        }
        return format(picture.length() > MAX_PICTURE ? picture.substring(0, MAX_PICTURE) : picture, t,
                localeFor(lang));
    }

    private static Locale localeFor(String lang) {
        if (lang == null || lang.isBlank()) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(lang.trim().replace('_', '-'));
        return locale.getLanguage().isEmpty() ? null : locale;
    }

    public static boolean valid(int[] t) {
        return t != null && t.length >= 5 && t[0] >= 1 && t[1] >= 1 && t[1] <= 12 && t[2] >= 1 && t[2] <= 31;
    }

    public static String switchValue(List<String> args, String name) {
        String value = null;
        for (int i = 1; i + 1 < args.size(); i++) {
            if (args.get(i).equals(name)) {
                value = args.get(i + 1);
            }
        }
        return value;
    }

    public static String format(String p, int[] t) {
        return format(p, t, null);
    }

    private static String format(String p, int[] t, Locale locale) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '\'') {
                int end = p.indexOf('\'', i + 1);
                end = end < 0 ? p.length() : end;
                out.append(p, i + 1, end);
                i = end + 1;
                continue;
            }
            String rest = p.substring(i).toLowerCase(Locale.ROOT);
            if (rest.startsWith("am/pm") || rest.startsWith("a/p")) {
                boolean full = rest.startsWith("am/pm");
                String mark = t[3] < 12 ? (full ? "AM" : "A") : (full ? "PM" : "P");
                out.append(Character.isLowerCase(c) ? mark.toLowerCase(Locale.ROOT) : mark);
                i += full ? 5 : 3;
                continue;
            }
            int n = 1;
            while (i + n < p.length() && p.charAt(i + n) == c) {
                n++;
            }
            switch (c) {
                case 'y', 'Y' -> out.append(n <= 2 ? two(t[0] % 100) : Integer.toString(t[0]));
                case 'M' -> out.append(n >= 4 ? monthName(t[1], locale, true)
                        : n == 3 ? monthName(t[1], locale, false) : n == 2 ? two(t[1])
                                : Integer.toString(t[1]));
                case 'd', 'D' -> {
                    String day = dayName(t[0], t[1], t[2], locale, true);
                    out.append(n >= 4 ? day : n == 3 ? dayName(t[0], t[1], t[2], locale, false)
                            : n == 2 ? two(t[2]) : Integer.toString(t[2]));
                }
                case 'H' -> out.append(n >= 2 ? two(t[3]) : Integer.toString(t[3]));
                case 'h' -> {
                    int h = t[3] % 12 == 0 ? 12 : t[3] % 12;
                    out.append(n >= 2 ? two(h) : Integer.toString(h));
                }
                case 'm' -> out.append(n >= 2 ? two(t[4]) : Integer.toString(t[4]));
                case 's', 'S' -> {
                    int s = t.length > 5 ? t[5] : 0;
                    out.append(n >= 2 ? two(s) : Integer.toString(s));
                }
                default -> out.append(String.valueOf(c).repeat(n));
            }
            i += n;
        }
        return out.toString();
    }

    private static String monthName(int month, Locale locale, boolean full) {
        if (locale == null) {
            String name = MONTHS[month - 1];
            return full ? name : name.substring(0, 3);
        }
        return Month.of(month).getDisplayName(full ? TextStyle.FULL : TextStyle.SHORT, locale);
    }

    private static String dayName(int y, int m, int d, Locale locale, boolean full) {
        int idx = dayOfWeek(y, m, d);
        if (locale == null) {
            String name = DAYS[idx];
            return full ? name : name.substring(0, 3);
        }
        return DayOfWeek.of(idx + 1).getDisplayName(full ? TextStyle.FULL : TextStyle.SHORT, locale);
    }

    private static String two(int v) {
        return v < 10 ? "0" + v : Integer.toString(v);
    }

    private static int dayOfWeek(int y, int m, int d) {
        try {
            return LocalDate.of(y, m, d).getDayOfWeek().getValue() - 1;
        } catch (DateTimeException e) {
            return 0;
        }
    }
}
