import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;

import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.extract.PdfFiles;

/** Times PageReader construction + reading page 1 only, on a many-page fixture whose pages each carry their own resources. */
public class SeedBench {
    public static void main(String[] args) throws Exception {
        Path pdf = Path.of(args[0]);
        int reps = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        long cpu0 = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            System.out.println("pages=" + doc.getNumberOfPages());
            // warmup
            for (int i = 0; i < 2; i++) {
                PageReader r = new PageReader(doc);
                int[] glyphs = {0};
                r.read(0, 0, true, p -> glyphs[0] += p.glyphs().size());
                System.out.println("warmup glyphs=" + glyphs[0]);
            }
            List<double[]> rows = new ArrayList<>();
            for (int i = 0; i < reps; i++) {
                long wall0 = System.nanoTime();
                long cpuStart = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
                PageReader r = new PageReader(doc);
                r.read(0, 0, true, p -> {});
                long cpuEnd = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
                long wall1 = System.nanoTime();
                double wallMs = (wall1 - wall0) / 1e6;
                double cpuMs = (cpuEnd - cpuStart) / 1e6;
                rows.add(new double[] {wallMs, cpuMs});
                System.out.printf("rep%d wall=%.1fms cpu=%.1fms%n", i + 1, wallMs, cpuMs);
            }
            rows.sort((a, b) -> Double.compare(a[1], b[1]));
            double[] med = rows.get(rows.size() / 2);
            System.out.printf("MEDIAN wall=%.1fms cpu=%.1fms%n", med[0], med[1]);
        }
        System.out.println("processCpuTotalMs=" + (ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - cpu0) / 1e6);
    }
}
