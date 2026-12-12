package stirling.software.officeconvert.topdf.html;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;

final class MarginBoxes {

    private static final String[] PLACES = {"left", "center", "right"};

    private static final int MAX_CONTENT_CHARS = 2_000;

    private MarginBoxes() {}

    static boolean any(Map<String, Map<String, String>> boxes) {
        for (Map<String, String> d : boxes.values()) {
            if (!content(d.get("content"), null).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static DocSink.HeaderFooterSet running(Map<String, Map<String, String>> boxes, Look base, float width) {
        return new DocSink.HeaderFooterSet(edge(boxes, "top", base, width), edge(boxes, "bottom", base, width),
                List.of(), List.of(), false);
    }

    private record Slot(String name, float x0, float x1, float y0, float y1, Paragraph.Align align, int valign) {}

    // valign: 0 top of the region, 1 its middle, 2 its bottom; the corner and side-edge boxes a header
    // paragraph cannot reach, placed as page-absolute text boxes (Chrome's defaults in css-page-3 section 6.2:
    // corners align toward the page centre and middle of their strip, side boxes centre across their strip
    // and align to the top, middle or bottom of the page area)
    static List<Inline> sideBoxes(Map<String, Map<String, String>> boxes, Look base, Section page) {
        float mL = page.marginLeft;
        float mR = page.pageWidth - page.marginRight;
        float mT = page.marginTop;
        float mB = page.pageHeight - page.marginBottom;
        List<Slot> slots = List.of(
                new Slot("top-left-corner", 0, mL, 0, mT, Paragraph.Align.RIGHT, 1),
                new Slot("top-right-corner", mR, page.pageWidth, 0, mT, Paragraph.Align.LEFT, 1),
                new Slot("bottom-left-corner", 0, mL, mB, page.pageHeight, Paragraph.Align.RIGHT, 1),
                new Slot("bottom-right-corner", mR, page.pageWidth, mB, page.pageHeight, Paragraph.Align.LEFT, 1),
                new Slot("left-top", 0, mL, mT, mB, Paragraph.Align.CENTER, 0),
                new Slot("left-middle", 0, mL, mT, mB, Paragraph.Align.CENTER, 1),
                new Slot("left-bottom", 0, mL, mT, mB, Paragraph.Align.CENTER, 2),
                new Slot("right-top", mR, page.pageWidth, mT, mB, Paragraph.Align.CENTER, 0),
                new Slot("right-middle", mR, page.pageWidth, mT, mB, Paragraph.Align.CENTER, 1),
                new Slot("right-bottom", mR, page.pageWidth, mT, mB, Paragraph.Align.CENTER, 2));
        List<Inline> out = new ArrayList<>();
        for (Slot slot : slots) {
            Map<String, String> d = boxes.get(slot.name());
            if (d == null) {
                continue;
            }
            Map<String, String> own = new HashMap<>(d);
            Css.expandShorthands(own);
            float regionW = Math.max(1, slot.x1() - slot.x0());
            RunStyle style = base.child(own, regionW, false).run();
            List<Inline> inlines = content(own.get("content"), style);
            if (inlines.isEmpty()) {
                continue;
            }
            Paragraph p = new Paragraph();
            p.align = slot.align();
            p.inlines.addAll(inlines);
            float width = Math.max(regionW, estimated(p, style));
            float height = Math.max(Measure.height(List.of(p), width), style.size() * 1.2f) * 1.25f + 2;
            float x = switch (slot.align()) {
                case CENTER -> (slot.x0() + slot.x1()) / 2 - width / 2;
                case RIGHT -> slot.x1() - width;
                default -> slot.x0();
            };
            float y = switch (slot.valign()) {
                case 0 -> slot.y0();
                case 2 -> slot.y1() - height;
                default -> (slot.y0() + slot.y1()) / 2 - height / 2;
            };
            x = Math.max(0, Math.min(x, Math.max(0, page.pageWidth - width)));
            y = Math.max(0, Math.min(y, Math.max(0, page.pageHeight - height)));
            out.add(new Inline.TextBox(x, y, width, height, -1, 0, 0, 0, List.of(p), -1, 0, false, true, 0, -1,
                    false, 0, false, false));
        }
        return out;
    }

    // Measure counts text runs only; a page field or running string still takes room in the box
    private static float estimated(Paragraph p, RunStyle style) {
        float width = Measure.unwrapped(List.of(p));
        for (Inline in : p.inlines) {
            if (in instanceof Inline.PageNumber n) {
                width += Measure.width(n.total() ? "000000" : "000", n.style() == null ? style : n.style());
            } else if (in instanceof Inline.RunningText r) {
                width += Measure.width("xxxxxxxx", r.style() == null ? style : r.style());
            }
        }
        return width;
    }

    private static List<Paragraph> edge(Map<String, Map<String, String>> boxes, String edge, Look base, float width) {
        Map<String, List<Inline>> parts = new LinkedHashMap<>();
        RunStyle last = base.run();
        for (String place : PLACES) {
            Map<String, String> d = boxes.get(edge + "-" + place);
            if (d == null) {
                continue;
            }
            Map<String, String> own = new HashMap<>(d);
            Css.expandShorthands(own);
            RunStyle style = base.child(own, width, false).run();
            List<Inline> inlines = content(own.get("content"), style);
            if (!inlines.isEmpty()) {
                parts.put(place, inlines);
                last = style;
            }
        }
        if (parts.isEmpty()) {
            return List.of();
        }
        Paragraph p = new Paragraph();
        if (parts.size() == 1) {
            String place = parts.keySet().iterator().next();
            p.align = switch (place) {
                case "center" -> Paragraph.Align.CENTER;
                case "right" -> Paragraph.Align.RIGHT;
                default -> Paragraph.Align.LEFT;
            };
            p.inlines.addAll(parts.get(place));
        } else {
            p.tabs.add(new Paragraph.TabStop(width / 2, Paragraph.TabStop.Kind.CENTER, (char) 0));
            p.tabs.add(new Paragraph.TabStop(width, Paragraph.TabStop.Kind.RIGHT, (char) 0));
            p.inlines.addAll(parts.getOrDefault("left", List.of()));
            p.inlines.add(new Inline.Tab(last));
            p.inlines.addAll(parts.getOrDefault("center", List.of()));
            p.inlines.add(new Inline.Tab(last));
            p.inlines.addAll(parts.getOrDefault("right", List.of()));
        }
        return List.of(p);
    }

    static List<Inline> content(String value, RunStyle style) {
        List<Inline> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        String v = value.strip();
        if (v.isEmpty() || v.equalsIgnoreCase("none") || v.equalsIgnoreCase("normal") || v.length() > MAX_CONTENT_CHARS) {
            return out;
        }
        int i = 0;
        while (i < v.length()) {
            char c = v.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '"' || c == '\'') {
                StringBuilder text = new StringBuilder();
                int j = i + 1;
                while (j < v.length() && v.charAt(j) != c) {
                    char k = v.charAt(j);
                    if (k == '\\' && j + 1 < v.length()) {
                        int h = j + 1;
                        while (h < v.length() && h - j <= 6 && Character.digit(v.charAt(h), 16) >= 0) {
                            h++;
                        }
                        if (h > j + 1) {
                            int cp = Integer.parseInt(v.substring(j + 1, h), 16);
                            text.appendCodePoint(cp == 0xA || cp == 0 || cp > 0x10FFFF
                                    || cp >= 0xD800 && cp <= 0xDFFF ? ' ' : cp);
                            j = h < v.length() && Character.isWhitespace(v.charAt(h)) ? h + 1 : h;
                            continue;
                        }
                        char e = v.charAt(j + 1);
                        if (e != '\n') {
                            text.append(e);
                        }
                        j += 2;
                        continue;
                    }
                    text.append(k);
                    j++;
                }
                if (!text.isEmpty()) {
                    out.add(new Inline.Text(text.toString(), style, null, -1));
                }
                i = j + 1;
            } else {
                int j = i;
                int depth = 0;
                while (j < v.length() && (depth > 0 || !Character.isWhitespace(v.charAt(j)))) {
                    if (v.charAt(j) == '(') {
                        depth++;
                    } else if (v.charAt(j) == ')') {
                        depth--;
                    }
                    j++;
                }
                String token = v.substring(i, j).toLowerCase(Locale.ROOT).replace(" ", "");
                String raw = v.substring(i, j).replace(" ", "");
                if (token.startsWith("string(") && raw.endsWith(")")) {
                    String[] args = raw.substring(7, raw.length() - 1).split(",");
                    String policy = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "first";
                    if (!args[0].isEmpty() && args[0].length() <= 64) {
                        out.add(new Inline.RunningText(args[0] + "/" + policy, "", style));
                    }
                } else if (token.startsWith("counter(page") && !token.startsWith("counter(pages")) {
                    out.add(new Inline.PageNumber(style, false));
                } else if (token.startsWith("counter(pages")) {
                    out.add(new Inline.PageNumber(style, true));
                }
                i = j;
            }
        }
        return out;
    }
}
