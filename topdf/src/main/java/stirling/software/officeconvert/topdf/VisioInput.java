package stirling.software.officeconvert.topdf;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.memory.Admission;
import stirling.software.officeconvert.topdf.OfficeToPdf.Options;
import stirling.software.officeconvert.topdf.OfficeToPdf.Result;
import stirling.software.officeconvert.topdf.io.LegacyOffice;
import stirling.software.officeconvert.topdf.vsdx.VsdxPackage;

final class VisioInput {

    private VisioInput() {}

    static Long estimate(Path source) throws IOException {
        if (!VsdxPackage.is(source)) {
            refuseNamedJunk(source);
            return null;
        }
        return VsdxPackage.estimate(Files.size(source)) + 2 * Admission.BASE_BYTES;
    }

    static Result render(Path source, OutputStream sink, Options options, OfficeToPdf.Renderer renderer)
            throws IOException {
        if (!VsdxPackage.is(source)) {
            refuseNamedJunk(source);
            return null;
        }
        Path pptx = Files.createTempFile("office-to-pdf-", ".pptx");
        try {
            VsdxPackage.Outcome outcome;
            Admission.Ticket ticket = Admission.jvm().enter(VsdxPackage.estimate(Files.size(source)));
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(pptx), 1 << 16)) {
                outcome = VsdxPackage.write(source, os);
            } finally {
                ticket.close();
            }
            OfficeToPdf.stopIfInterrupted();
            Result r = OfficeToPdf.render(pptx, OfficeToPdf.Format.PPTX, sink, options,
                    (s, job) -> renderer.render(source, job), OfficeToPdf.REWRITTEN);
            List<String> warnings = new ArrayList<>(r.warnings());
            for (String w : outcome.warnings()) {
                String c = RenderJob.clean(w);
                if (c != null && !warnings.contains(c)) {
                    warnings.add(c);
                }
            }
            return new Result(r.pages(), r.truncated() || outcome.lost(), warnings, r.pageLimitReached());
        } finally {
            OfficeToPdf.deleteQuietly(pptx);
        }
    }

    // A file named for a Visio package format whose bytes are no other kind of document either is refused as
    // Visio, as a legacy .vsd is, instead of as a generic zip. Zip packages of other kinds, OLE2 drawings
    // (read from their preview) and RTF or XML text keep their content-based handling.
    private static void refuseNamedJunk(Path source) throws IOException {
        String ext = extension(source);
        boolean named = switch (ext) {
            case "vsdx", "vsdm", "vssx", "vssm", "vstx", "vstm" -> true;
            default -> false;
        };
        if (named && !otherContent(source)) {
            throw new UnsupportedFormatException(UnsupportedFormats.byExtension(ext));
        }
    }

    private static boolean otherContent(Path source) throws IOException {
        if (LegacyOffice.ole2(source)) {
            return true;
        }
        try (InputStream in = Files.newInputStream(source)) {
            byte[] head = in.readNBytes(2);
            return head.length >= 1 && (head[0] == '{' || head[0] == '<')
                    || head.length >= 2 && head[0] == 'P' && head[1] == 'K';
        }
    }

    private static String extension(Path file) {
        Path name = file.getFileName();
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1);
    }
}
