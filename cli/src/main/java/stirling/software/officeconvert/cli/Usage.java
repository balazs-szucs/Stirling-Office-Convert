package stirling.software.officeconvert.cli;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class Usage extends Exception {

    record Expanded(String[] args, Set<Integer> literalValues) {}

    Usage(String message) {
        super(message, null, false, false);
    }

    static String value(String[] args, int i, String option) throws Usage {
        if (i >= args.length) {
            throw new Usage(option + " needs a value");
        }
        return args[i];
    }

    static String value(String[] args, int i, String option, Set<String> options, Set<Integer> literalValues)
            throws Usage {
        String v = value(args, i, option);
        if (literalValues.contains(i)) {
            return v;
        }
        int eq = v.indexOf('=');
        String base = eq > 0 ? v.substring(0, eq) : v;
        if (options.contains(base)) {
            throw new Usage(option + " needs a value, not the option " + v + " (write " + option + "=" + v
                    + " for a literal value)");
        }
        return v;
    }

    static Expanded expand(String[] args, Set<String> valueOptions) {
        List<String> out = new ArrayList<>(args.length);
        Set<Integer> literal = new HashSet<>();
        for (String a : args) {
            String name = null;
            String val = null;
            if (a.startsWith("--") && a.contains("=")) {
                int eq = a.indexOf('=');
                if (valueOptions.contains(a.substring(0, eq))) {
                    name = a.substring(0, eq);
                    val = a.substring(eq + 1);
                }
            } else if (a.startsWith("-o") && a.length() > 2) {
                name = "-o";
                val = a.substring(2).startsWith("=") ? a.substring(3) : a.substring(2);
            }
            if (name == null) {
                out.add(a);
            } else {
                out.add(name);
                literal.add(out.size());
                out.add(val);
            }
        }
        return new Expanded(out.toArray(String[]::new), Set.copyOf(literal));
    }

    static Path path(String s) throws Usage {
        if (s.isEmpty()) {
            throw new Usage("an empty path was given; name a file or folder");
        }
        try {
            return Path.of(s);
        } catch (InvalidPathException e) {
            throw new Usage("not a valid path: " + s);
        }
    }

    static float number(String s, String option) throws Usage {
        try {
            return Float.parseFloat(s.strip());
        } catch (NumberFormatException e) {
            throw new Usage(option + " needs a number, not '" + s + "'");
        }
    }
}
