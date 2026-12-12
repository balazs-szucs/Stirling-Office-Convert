package stirling.software.officeconvert.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import stirling.software.officeconvert.optimize.HyperCompress;
import stirling.software.officeconvert.optimize.HyperOptions;

/** Hyper Compress-shaped CLI surface (clean-room SPEC §10.3) layered over {@link HyperCompress}. */
final class HyperCli {

    private HyperCli() {}

    static boolean applies(String[] argv) {
        for (String arg : argv) {
            String flag = arg.contains("=") ? arg.substring(0, arg.indexOf('=')) : arg;
            switch (flag) {
                case "--preset", "--target-size", "--report", "--set", "--mrc", "--brotli",
                        "--resolve-options", "--version" -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    private static final class Usage extends Exception {
        Usage(String message) {
            super(message);
        }
    }

    static int run(String[] argv) {
        try {
            Parsed parsed = parse(argv);
            if (parsed.help) {
                System.out.print(USAGE);
                return 0;
            }
            if (parsed.version) {
                System.out.println("office-convert hyper-compatible 1.0");
                return 0;
            }
            HyperOptions options = HyperOptions.resolve(parsed.preset, parsed.sets);
            if (parsed.resolveOptions) {
                System.out.println(options.toJson());
                return 0;
            }
            if (parsed.input == null) {
                throw new Usage("an input PDF is required");
            }
            Path out = parsed.output;
            if (out == null) {
                out = defaultOutput(parsed.input);
            }
            HyperCompress.Result result = HyperCompress.compress(parsed.input, out, options, parsed.password,
                    parsed.targetBytes, parsed.report);
            for (String warning : result.warnings()) {
                System.err.println("warning: " + warning);
            }
            if (!parsed.quiet) {
                long in = result.originalSize();
                long outSize = result.compressedSize();
                long pct = in == 0 ? 0 : Math.round(100.0 * (in - outSize) / in);
                StringBuilder line = new StringBuilder();
                line.append(out).append('\n');
                line.append(in).append(" -> ").append(outSize).append(" bytes (").append(pct)
                        .append("% smaller)");
                if (result.signed() && result.originalKept()) {
                    line.append(" [signed: original preserved]");
                } else if (result.metTarget() != null) {
                    line.append(result.metTarget() ? " [target met]" : " [target NOT met - best effort]");
                }
                System.out.println(line);
            }
            return 0;
        } catch (Usage e) {
            System.err.println("error: " + e.getMessage());
            System.err.println(USAGE);
            System.err.println("run \"office-convert --help\" for more information.");
            return 2;
        } catch (HyperCompress.HyperException e) {
            System.err.println("error: " + e.getMessage());
            return 1;
        } catch (IOException e) {
            System.err.println("error: " + e.getMessage());
            return 1;
        }
    }

    private record Parsed(Path input, Path output, String password, HyperOptions.Preset preset,
            Map<String, String> sets, Long targetBytes, Path report, boolean quiet, boolean help,
            boolean version, boolean resolveOptions) {}

    private static Parsed parse(String[] argv) throws Usage {
        Path input = null;
        Path output = null;
        String password = null;
        HyperOptions.Preset preset = HyperOptions.Preset.MEDIUM;
        List<String> setList = new ArrayList<>();
        Long targetBytes = null;
        Path report = null;
        boolean quiet = false;
        boolean help = false;
        boolean version = false;
        boolean resolveOptions = false;
        for (int i = 0; i < argv.length; i++) {
            String arg = argv[i];
            String inline = null;
            String flag = arg;
            if (arg.startsWith("--") && arg.contains("=")) {
                int eq = arg.indexOf('=');
                flag = arg.substring(0, eq);
                inline = arg.substring(eq + 1);
            }
            switch (flag) {
                case "-h", "--help" -> help = true;
                case "--version" -> version = true;
                case "--resolve-options" -> resolveOptions = true;
                case "--optimize" -> {
                    // Hyper mode implies optimize; the flag is accepted for compatibility.
                }
                case "--brotli" -> setList.add("brotli=true");
                case "-q", "--quiet" -> quiet = true;
                case "-o", "--output" -> output = Path.of(value(argv, ++i, inline, "--output expects a file path"));
                case "--preset" -> preset = preset(value(argv, ++i, inline,
                        "--preset expects one of low, medium, high, lossless"));
                case "--password" -> password = value(argv, ++i, inline, "--password expects a value");
                case "--mrc" -> {
                    String mrc = value(argv, ++i, inline, "--mrc expects off, auto or force");
                    switch (mrc.strip().toLowerCase(Locale.ROOT)) {
                        case "off", "auto", "force" -> setList.add("mrc=" + mrc.strip());
                        default -> throw new Usage("--mrc expects off, auto or force");
                    }
                }
                case "--set" -> {
                    String kv = value(argv, ++i, inline, "--set expects key=value");
                    if (!kv.contains("=") || kv.indexOf('=') == 0) {
                        throw new Usage("--set expects key=value");
                    }
                    setList.add(kv);
                }
                case "--target-size" -> targetBytes = targetSize(
                        value(argv, ++i, inline, "--target-size expects a size like 2MB, 500KB or a byte count"));
                case "--report" -> report = Path.of(value(argv, ++i, inline, "--report expects a file path"));
                case "--image-dpi" -> setList.add("maxDpi=" + value(argv, ++i, inline, "--image-dpi expects a value"));
                case "--image-quality" -> {
                    String q = value(argv, ++i, inline, "--image-quality expects a value");
                    setList.add("imageQuality=" + imageQuality(q));
                }
                case "--grayscale" -> setList.add("grayscale=true");
                case "--effort" -> {
                    String effort = value(argv, ++i, inline, "--effort expects fast, default or max");
                    setList.add("speed=" + switch (effort.strip().toLowerCase(Locale.ROOT)) {
                        case "fast" -> "fast";
                        case "default" -> "balanced";
                        case "max" -> "quality";
                        default -> throw new Usage("--effort is fast, default or max, not '" + effort + "'");
                    });
                }
                case "--keep-private-data" -> {
                    setList.add("removeAppData=false");
                    setList.add("removeThumbnails=false");
                    setList.add("removeMetadata=false");
                }
                case "--timeout" -> value(argv, ++i, inline, "--timeout expects a value");
                default -> {
                    if (flag.startsWith("-") && flag.length() > 1) {
                        throw new Usage("unknown flag " + flag);
                    }
                    Path positional = Path.of(arg);
                    if (input == null) {
                        input = positional;
                    } else if (output == null) {
                        output = positional;
                    }
                    // Further plain arguments are ignored (Hyper behaviour).
                }
            }
        }
        return new Parsed(input, output, password, preset, HyperOptions.parseSets(setList), targetBytes, report,
                quiet, help, version, resolveOptions);
    }

    private static String value(String[] argv, int i, String inline, String missingMessage) throws Usage {
        if (inline != null) {
            return inline;
        }
        if (i >= argv.length) {
            throw new Usage(missingMessage);
        }
        return argv[i];
    }

    private static HyperOptions.Preset preset(String s) throws Usage {
        return switch (s.strip().toLowerCase(Locale.ROOT)) {
            case "low" -> HyperOptions.Preset.LOW;
            case "medium" -> HyperOptions.Preset.MEDIUM;
            case "high" -> HyperOptions.Preset.HIGH;
            case "lossless" -> HyperOptions.Preset.LOSSLESS;
            default -> throw new Usage("--preset expects one of low, medium, high, lossless");
        };
    }

    private static String imageQuality(String s) throws Usage {
        double q;
        try {
            q = Double.parseDouble(s.strip());
        } catch (NumberFormatException e) {
            throw new Usage("--image-quality is above 0 and at most 1, not '" + s + "'");
        }
        if (!(q > 0 && q <= 1)) {
            throw new Usage("--image-quality is above 0 and at most 1, not '" + s + "'");
        }
        return String.valueOf(Math.round(q * 100));
    }

    static long targetSize(String s) throws Usage {
        String v = s.strip();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d+(?:\\.\\d+)?)(B|KB|MB|K|M)?$", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(v);
        if (!m.matches()) {
            throw new Usage("--target-size expects a size like 2MB, 500KB or a byte count");
        }
        double amount;
        try {
            amount = Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            throw new Usage("--target-size expects a size like 2MB, 500KB or a byte count");
        }
        String unit = m.group(2) == null ? "B" : m.group(2).toUpperCase(Locale.ROOT);
        long multiplier = switch (unit) {
            case "B" -> 1L;
            case "K", "KB" -> 1024L;
            case "M", "MB" -> 1024L * 1024L;
            default -> throw new Usage("--target-size expects a size like 2MB, 500KB or a byte count");
        };
        long bytes = (long) Math.floor(amount * multiplier);
        if (bytes <= 0) {
            throw new Usage("--target-size must be greater than zero");
        }
        return bytes;
    }

    private static Path defaultOutput(Path input) {
        String name = input.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        Path parent = input.toAbsolutePath().getParent();
        return parent.resolve(stem + "-compressed.pdf");
    }

    private static final String USAGE = """
            Usage: office-convert <input.pdf> [output.pdf] [--preset low|medium|high|lossless]
                                          [--password PW] [--set key=value ...]
                                          [--brotli] [--mrc off|auto|force]
                                          [--target-size N[KB|MB]] [--report FILE]
                                          [--resolve-options]
            """;
}
