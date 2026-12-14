package stirling.software.officeconvert.layout;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.pdfbox.pdmodel.graphics.image.PDImage;

import stirling.software.officeconvert.extract.ImageBudget;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;

final class ScanRegions {

    private static final int GRID = 120;

    private ScanRegions() {}

    /**
     * Scratch buffers reused across the pages of one document. Every slot a page reads is rewritten (row strip, per-cell counters, cells,
     * word centres, prefix sums) or reset (seen marks) before use, so a later smaller page cannot observe an earlier page's grid. One workspace
     * belongs to one {@code PageAnalyzer}, which serves one conversion sequentially, so no synchronisation is needed.
     */
    static final class Workspace {
        private int[] strip = new int[0];
        private int[] dark = new int[0];
        private int[] needed = new int[0];
        private boolean[] decided = new boolean[0];
        private boolean[] whole = new boolean[0];
        private boolean[] ink = new boolean[0];
        private boolean[] seen = new boolean[0];
        private int[] stack = new int[0];
        private int[] prefix = new int[0];
        private float[] wordX = new float[0];
        private float[] wordY = new float[0];
    }

    static List<Box> find(ImageDraw scan, List<Line> ocrLines, float pageW, float pageH) {
        return find(scan, ocrLines, pageW, pageH, new Workspace());
    }

    static List<Box> find(ImageDraw scan, List<Line> ocrLines, float pageW, float pageH, Workspace ws) {
        PDImage image = scan.quarterTurns() != 0 || scan.flipH() || scan.flipV() || !plausibleShape(scan) ? null
                : ImageBudget.fitted(scan.image());
        if (image == null) {
            return List.of();
        }
        BufferedImage img;
        try {
            int sub = Math.max(1, image.getWidth() / (GRID * 4));
            img = image.getImage(null, sub);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        if (img == null) {
            return List.of();
        }
        float boxW = scan.right() - scan.x();
        float boxH = scan.bottom() - scan.top();
        int cols = GRID;
        int rows = Math.max(1, Math.round(GRID * boxH / boxW));
        int cells = rows * cols;
        if (ws.whole.length < cells) {
            ws.whole = new boolean[cells];
            ws.ink = new boolean[cells];
        }
        inkCells(img, cols, rows, ws);
        System.arraycopy(ws.whole, 0, ws.ink, 0, cells);
        maskWords(ws.ink, ocrLines, scan, cols, rows);
        int wordCount = wordCentres(ws, ocrLines);
        List<Box> out = new ArrayList<>();
        for (int[] c : components(ws.ink, cols, rows, ws)) {
            int area = (c[2] - c[0] + 1) * (c[3] - c[1] + 1);
            Box b = box(c, scan, cols, rows, pageW, pageH);
            if (c[4] >= 0.35f * area && b.area() >= 0.012f * pageW * pageH && b.width() >= 20 && b.height() >= 14) {
                out.add(b);
            }
        }
        prefixSums(ws.ink, cols, rows, ws);
        for (int[] c : clusters(components(ws.whole, cols, rows, ws), CLUSTER_GAP)) {
            int area = (c[2] - c[0] + 1) * (c[3] - c[1] + 1);
            Box b = box(c, scan, cols, rows, pageW, pageH);
            if (c[4] < SPARSE * area || b.area() < 0.012f * pageW * pageH || inside(c, ws, cols) < BARE * c[4]
                    || wordsIn(b, ws, wordCount) > FEW_WORDS || b.width() > MAX_ASPECT * b.height()
                    || b.height() > MAX_ASPECT * b.width()) {
                continue;
            }
            out.removeIf(o -> o.x() >= b.x() - 1 && o.right() <= b.right() + 1 && o.top() >= b.top() - 1
                    && o.bottom() <= b.bottom() + 1);
            out.add(b);
        }
        return out;
    }

    private static final int CLUSTER_GAP = 3;

    private static final float SPARSE = 0.15f;

    private static final int FEW_WORDS = 8;

    private static final float BARE = 0.6f;

    private static Box box(int[] c, ImageDraw scan, int cols, int rows, float pageW, float pageH) {
        float boxW = scan.right() - scan.x();
        float boxH = scan.bottom() - scan.top();
        float x = scan.x() + boxW * c[0] / cols;
        float top = scan.top() + boxH * c[1] / rows;
        float right = scan.x() + boxW * (c[2] + 1) / cols;
        float bottom = scan.top() + boxH * (c[3] + 1) / rows;
        return new Box(Math.max(0, x), Math.max(0, top), Math.min(pageW, right), Math.min(pageH, bottom));
    }

    private static void prefixSums(boolean[] ink, int cols, int rows, Workspace ws) {
        int stride = cols + 1;
        int need = (rows + 1) * stride;
        if (ws.prefix.length < need) {
            ws.prefix = new int[need];
        }
        int[] prefix = ws.prefix;
        Arrays.fill(prefix, 0, need, 0);
        for (int r = 0; r < rows; r++) {
            int rowSum = 0;
            int inkRow = r * cols;
            int sumRow = (r + 1) * stride;
            int aboveRow = r * stride;
            for (int c = 0; c < cols; c++) {
                rowSum += ink[inkRow + c] ? 1 : 0;
                prefix[sumRow + c + 1] = prefix[aboveRow + c + 1] + rowSum;
            }
        }
    }

    private static int inside(int[] c, Workspace ws, int cols) {
        int stride = cols + 1;
        int[] prefix = ws.prefix;
        return prefix[(c[3] + 1) * stride + c[2] + 1] - prefix[c[1] * stride + c[2] + 1]
                - prefix[(c[3] + 1) * stride + c[0]] + prefix[c[1] * stride + c[0]];
    }

    private static int wordCentres(Workspace ws, List<Line> lines) {
        int n = 0;
        for (Line l : lines) {
            n += l.words.size();
        }
        if (ws.wordX.length < n) {
            ws.wordX = new float[n];
            ws.wordY = new float[n];
        }
        int i = 0;
        for (Line l : lines) {
            float cy = (l.top + l.bottom) / 2f;
            for (Word w : l.words) {
                ws.wordX[i] = (w.x + w.right) / 2f;
                ws.wordY[i] = cy;
                i++;
            }
        }
        return n;
    }

    private static int wordsIn(Box b, Workspace ws, int wordCount) {
        int n = 0;
        float[] xs = ws.wordX;
        float[] ys = ws.wordY;
        for (int i = 0; i < wordCount; i++) {
            n += xs[i] >= b.x() && xs[i] <= b.right() && ys[i] >= b.top() && ys[i] <= b.bottom() ? 1 : 0;
        }
        return n;
    }

    private static List<int[]> clusters(List<int[]> parts, int gap) {
        List<int[]> out = new ArrayList<>();
        for (int[] p : parts) {
            if (p[4] >= 2) {
                // Parts come straight from components() and are used nowhere else, so merging may mutate them in place.
                out.add(p);
            }
        }
        if (out.size() >= MAX_PARTS) {
            return List.of();
        }
        boolean merged = true;
        while (merged) {
            merged = false;
            for (int i = 0; i < out.size(); i++) {
                int[] a = out.get(i);
                boolean grew = true;
                while (grew) {
                    grew = false;
                    for (int j = out.size() - 1; j > i; j--) {
                        int[] b = out.get(j);
                        if (b[0] <= a[2] + gap && a[0] <= b[2] + gap && b[1] <= a[3] + gap && a[1] <= b[3] + gap) {
                            a[0] = Math.min(a[0], b[0]);
                            a[1] = Math.min(a[1], b[1]);
                            a[2] = Math.max(a[2], b[2]);
                            a[3] = Math.max(a[3], b[3]);
                            a[4] += b[4];
                            out.remove(j);
                            grew = true;
                            merged = true;
                        }
                    }
                }
            }
        }
        return out;
    }

    private static final int MAX_PARTS = 600;

    private static final float MAX_ASPECT = 8;

    private static boolean plausibleShape(ImageDraw scan) {
        float boxW = scan.right() - scan.x();
        float boxH = scan.bottom() - scan.top();
        int w = scan.image().getWidth();
        int h = scan.image().getHeight();
        return boxW > 0 && boxH > 0 && w > 0 && h > 0
                && boxH / boxW <= MAX_ASPECT && boxW / boxH <= MAX_ASPECT
                && (float) h / w <= MAX_ASPECT && (float) w / h <= MAX_ASPECT;
    }

    // Reads the scan one row strip at a time (a single image row in a reused int[w]) instead of
    // buffering every pixel of the page in the workspace across pages. Cells in a cell row are
    // accumulated row by row with the same early exit as a whole-buffer scan: a cell is decided
    // as soon as its dark count reaches the 0.3f share, or falls where even an all-dark
    // remainder cannot, and its remaining pixels are then skipped. The decided outcome is the
    // same boolean the whole-buffer scan produced for every cell.
    private static void inkCells(BufferedImage img, int cols, int rows, Workspace ws) {
        int w = img.getWidth();
        int h = img.getHeight();
        boolean[] ink = ws.whole;
        if (w <= 0 || h <= 0) {
            Arrays.fill(ink, 0, rows * cols, false);
            return;
        }
        if (ws.strip.length < w) {
            ws.strip = new int[w];
        }
        if (ws.dark.length < cols) {
            ws.dark = new int[cols];
            ws.needed = new int[cols];
            ws.decided = new boolean[cols];
        }
        int[] strip = ws.strip;
        int[] dark = ws.dark;
        int[] needed = ws.needed;
        boolean[] decided = ws.decided;
        for (int r = 0; r < rows; r++) {
            int y0 = r * h / rows;
            int y1 = Math.max(y0 + 1, (r + 1) * h / rows);
            int yEnd = Math.min(h, y1);
            int cellH = yEnd - y0;
            Arrays.fill(dark, 0, cols, 0);
            int open = 0;
            for (int c = 0; c < cols; c++) {
                int x0 = c * w / cols;
                int xEnd = Math.min(w, Math.max(x0 + 1, (c + 1) * w / cols));
                int cellW = xEnd - x0;
                if (cellW <= 0 || cellH <= 0) {
                    needed[c] = 1;
                    decided[c] = true;
                    continue;
                }
                // Smallest dark count reaching the same 0.3f share of this cell.
                needed[c] = (int) Math.ceil(0.3f * cellW * cellH);
                decided[c] = false;
                open++;
            }
            for (int y = y0; y < yEnd && open > 0; y++) {
                img.getRGB(0, y, w, 1, strip, 0, w);
                int scannedRows = y - y0;
                for (int c = 0; c < cols; c++) {
                    if (decided[c]) {
                        continue;
                    }
                    int x0 = c * w / cols;
                    int xEnd = Math.min(w, Math.max(x0 + 1, (c + 1) * w / cols));
                    int cellW = xEnd - x0;
                    int total = cellW * cellH;
                    int need = needed[c];
                    int d = dark[c];
                    boolean cellOpen = true;
                    for (int x = x0; x < xEnd; x++) {
                        if (darkPixel(strip[x])) {
                            d++;
                        }
                        int scanned = scannedRows * cellW + (x - x0 + 1);
                        if (d >= need || d + (total - scanned) < need) {
                            cellOpen = false;
                            break;
                        }
                    }
                    dark[c] = d;
                    if (!cellOpen) {
                        decided[c] = true;
                        open--;
                    }
                }
            }
            for (int c = 0; c < cols; c++) {
                ink[r * cols + c] = dark[c] >= needed[c];
            }
        }
    }

    private static boolean darkPixel(int px) {
        int red = (px >> 16) & 0xFF;
        int green = (px >> 8) & 0xFF;
        int blue = px & 0xFF;
        int max = Math.max(red, Math.max(green, blue));
        int min = Math.min(red, Math.min(green, blue));
        return max - min > 40 || (red * 299 + green * 587 + blue * 114) / 1000 < 190;
    }

    private static void maskWords(boolean[] ink, List<Line> lines, ImageDraw scan, int cols, int rows) {
        float boxW = scan.right() - scan.x();
        float boxH = scan.bottom() - scan.top();
        for (Line l : lines) {
            for (Word w : l.words) {
                int c0 = (int) Math.floor((w.x - scan.x()) / boxW * cols) - 1;
                int c1 = (int) Math.ceil((w.right - scan.x()) / boxW * cols) + 1;
                int r0 = (int) Math.floor((l.top - scan.top()) / boxH * rows) - 1;
                int r1 = (int) Math.ceil((l.bottom - scan.top()) / boxH * rows) + 1;
                for (int r = Math.max(0, r0); r < Math.min(rows, r1); r++) {
                    for (int c = Math.max(0, c0); c < Math.min(cols, c1); c++) {
                        ink[r * cols + c] = false;
                    }
                }
            }
        }
    }

    private static List<int[]> components(boolean[] ink, int cols, int rows, Workspace ws) {
        int cells = rows * cols;
        if (ws.seen.length < cells) {
            ws.seen = new boolean[cells];
            ws.stack = new int[cells];
        } else {
            Arrays.fill(ws.seen, 0, cells, false);
        }
        boolean[] seen = ws.seen;
        int[] stack = ws.stack;
        List<int[]> out = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int start = r * cols + c;
                if (!ink[start] || seen[start]) {
                    continue;
                }
                int[] comp = {c, r, c, r, 0};
                int top = 0;
                stack[top++] = start;
                seen[start] = true;
                while (top > 0) {
                    int cell = stack[--top];
                    int cr = cell / cols;
                    int cc = cell % cols;
                    comp[0] = Math.min(comp[0], cc);
                    comp[1] = Math.min(comp[1], cr);
                    comp[2] = Math.max(comp[2], cc);
                    comp[3] = Math.max(comp[3], cr);
                    comp[4]++;
                    for (int dr = -1; dr <= 1; dr++) {
                        int nr = cr + dr;
                        if (nr < 0 || nr >= rows) {
                            continue;
                        }
                        for (int dc = -1; dc <= 1; dc++) {
                            int nc = cc + dc;
                            int next = nr * cols + nc;
                            if (nc >= 0 && nc < cols && ink[next] && !seen[next]) {
                                seen[next] = true;
                                stack[top++] = next;
                            }
                        }
                    }
                }
                out.add(comp);
            }
        }
        return out;
    }
}
