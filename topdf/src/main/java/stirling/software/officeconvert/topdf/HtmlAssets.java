package stirling.software.officeconvert.topdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

public interface HtmlAssets {

    HtmlAssets NONE = reference -> null;

    long MAX_ASSET_BYTES = 64L << 20;

    default String base() {
        return "";
    }

    byte[] read(String reference) throws IOException;

    default boolean absoluteWeb() {
        return false;
    }

    default boolean contentIds() {
        return false;
    }

    /** The in-root reference an absolute local path (a {@code file:} URL or a {@code /} path) names, or null. */
    default String rooted(String reference) {
        return null;
    }

    default HtmlAssets session() {
        return this;
    }

    static HtmlAssets folder(Path root, String page) throws IOException {
        Objects.requireNonNull(page, "page");
        Path real = root.toRealPath();
        return new HtmlAssets() {
            @Override
            public String base() {
                return page;
            }

            @Override
            public String rooted(String reference) {
                Path path = absolute(reference);
                if (path == null) {
                    return null;
                }
                Path target;
                try {
                    target = Files.exists(path) ? path.toRealPath() : path.normalize();
                } catch (IOException e) {
                    return null;
                }
                if (!target.startsWith(real)) {
                    return null;
                }
                String joined = real.relativize(target).toString().replace('\\', '/');
                return packagePath(joined) ? joined : null;
            }

            @Override
            public byte[] read(String reference) throws IOException {
                if (!packagePath(reference)) {
                    return null;
                }
                Path file = real.resolve(reference).normalize();
                if (!file.startsWith(real) || !Files.exists(file)) {
                    return null;
                }
                Path resolved = file.toRealPath();
                if (!resolved.startsWith(real) || !Files.isRegularFile(resolved)
                        || Files.size(resolved) > MAX_ASSET_BYTES) {
                    return null;
                }
                try (InputStream in = Files.newInputStream(resolved)) {
                    byte[] bytes = in.readNBytes((int) MAX_ASSET_BYTES + 1);
                    return bytes.length > MAX_ASSET_BYTES ? null : bytes;
                }
            }
        };
    }

    static boolean packagePath(String reference) {
        if (reference == null || reference.isEmpty() || reference.startsWith("/") || reference.indexOf(':') >= 0
                || reference.indexOf('\\') >= 0 || reference.indexOf('\0') >= 0) {
            return false;
        }
        for (String step : reference.split("/", -1)) {
            if (step.isEmpty() || step.equals(".") || step.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private static Path absolute(String reference) {
        if (reference == null) {
            return null;
        }
        String r = reference.strip();
        int query = r.indexOf('?');
        int fragment = r.indexOf('#');
        int cut = query < 0 ? fragment : fragment < 0 ? query : Math.min(query, fragment);
        if (cut >= 0) {
            r = r.substring(0, cut);
        }
        if (r.regionMatches(true, 0, "file:", 0, 5)) {
            try {
                URI uri = new URI(r.replace(" ", "%20"));
                String host = uri.getHost();
                if (host != null && !host.isEmpty() && !host.equalsIgnoreCase("localhost")) {
                    return null;
                }
                return uri.getPath() == null ? null : Paths.get(uri);
            } catch (URISyntaxException | RuntimeException e) {
                String rest = r.substring(5);
                if (rest.startsWith("//")) {
                    rest = rest.substring(2);
                    int slash = rest.indexOf('/');
                    if (slash < 0) {
                        return null;
                    }
                    String host = rest.substring(0, slash);
                    if (!host.isEmpty() && !host.equalsIgnoreCase("localhost")) {
                        return null;
                    }
                    rest = rest.substring(slash);
                }
                String path = percentDecoded(rest);
                return path.startsWith("/") ? Paths.get(path) : null;
            }
        }
        return r.startsWith("/") ? Paths.get(percentDecoded(r)) : null;
    }

    private static String percentDecoded(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int hi = c == '%' && i + 2 < s.length() ? Character.digit(s.charAt(i + 1), 16) : -1;
            int lo = i + 2 < s.length() ? Character.digit(s.charAt(i + 2), 16) : -1;
            if (hi >= 0 && lo >= 0) {
                out.write(hi << 4 | lo);
                i += 2;
            } else {
                byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
