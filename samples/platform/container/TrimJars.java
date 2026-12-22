import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Makes the jars of an image smaller in its build stage (Day 14, ADR-027). Dependency-free, run as
 * {@code java TrimJars.java <directory> [--shrink <jar regex>]... [--extract <jar regex>=<directory>]...}.
 *
 * <ol>
 *   <li><b>Native code of other platforms.</b> Libraries such as ONNX Runtime, Netty, zstd and Snappy ship native code for
 *   every system; the image runs on linux x86_64 only. A native entry is kept only when its path names no other platform.</li>
 *   <li><b>--shrink</b>: jars of generated protobuf code (the whole Envoy API, Google's common protos, our contracts) are cut to
 *   the classes the application reaches. A class is reached when its name appears in the constant pool of a reached class or of
 *   any class outside the shrunk jars; names in strings count too, so a lookup by name keeps its class. This over-approximates,
 *   which is the safe direction. Afterwards every kept class is loaded and initialised: a missing class fails the build here,
 *   not a call in production.</li>
 *   <li><b>--extract</b>: native libraries of a jar are moved to a directory, so the library loads from the read-only image
 *   instead of being unpacked to /tmp at start, which a /tmp mounted noexec forbids.</li>
 * </ol>
 * Rewritten jars keep the permissions of the original (the image runs as user 1000 and must read them).
 */
public final class TrimJars {

    static final Pattern NATIVE = Pattern.compile("(?i)\\.(so|dll|dylib|jnilib|a|lib|pdb)$|\\.dsym/");
    static final Pattern FOREIGN = Pattern.compile("(?i)(osx|darwin|mac|windows|win32|win-|android|freebsd|sunos|aix|aarch_?64|arm64"
            + "|/arm|armv\\d|armhf|i386|/x86/|x86_32|ppc|s390|riscv|loongarch|mips|\\.dll$|\\.dylib|\\.jnilib|\\.dsym/)");
    static final Pattern SLASHED = Pattern.compile("[A-Za-z_$][\\w$]*(?:/[\\w$]+)+");
    static final Pattern DOTTED = Pattern.compile("[A-Za-z_$][\\w$]*(?:\\.[\\w$]+)+");

    private TrimJars() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length % 2 == 0) {
            System.err.println("usage: java TrimJars.java <directory> [--shrink <jar regex>]... [--extract <jar regex>=<directory>]...");
            System.exit(2);
        }
        Path root = Path.of(args[0]);
        List<Pattern> shrink = new ArrayList<>();
        Map<Pattern, Path> extract = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i += 2) {
            switch (args[i]) {
                case "--shrink" -> shrink.add(Pattern.compile(args[i + 1]));
                case "--extract" -> {
                    String[] parts = args[i + 1].split("=", 2);
                    extract.put(Pattern.compile(parts[0]), Path.of(parts[1]));
                }
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        List<Path> jars;
        try (Stream<Path> files = Files.walk(root)) {
            jars = files.filter(p -> p.toString().endsWith(".jar")).sorted().toList();
        }
        long before = total(jars);
        for (Path jar : jars) {
            int removed = rewrite(jar, (name, data) -> NATIVE.matcher(name).find() && FOREIGN.matcher(name).find());
            if (removed > 0) {
                System.out.printf("%s: %d native entries of other platforms removed%n", jar.getFileName(), removed);
            }
        }
        for (Map.Entry<Pattern, Path> e : extract.entrySet()) {
            for (Path jar : matching(jars, e.getKey(), true)) {
                extractNative(jar, e.getValue());
            }
        }
        if (!shrink.isEmpty()) {
            shrink(root, jars, shrink);
        }
        System.out.printf("jars %.1f MB -> %.1f MB%n", before / 1048576.0, total(jars) / 1048576.0);
    }

    static List<Path> matching(List<Path> jars, Pattern p, boolean required) {
        List<Path> out = jars.stream().filter(j -> p.matcher(j.getFileName().toString()).matches()).toList();
        if (out.isEmpty() && required) {
            throw new IllegalStateException("no jar matches " + p + ": the setting in services.yaml is stale");
        }
        return out;
    }

    static long total(List<Path> jars) throws IOException {
        long n = 0;
        for (Path j : jars) {
            n += Files.size(j);
        }
        return n;
    }

    // ------------------------------------------------------------------ native code
    static void extractNative(Path jar, Path dir) throws IOException {
        Files.createDirectories(dir);
        List<String> moved = new ArrayList<>();
        rewrite(jar, (name, data) -> {
            if (!NATIVE.matcher(name).find()) {
                return false;
            }
            Path target = dir.resolve(name.substring(name.lastIndexOf('/') + 1));
            Files.write(target, data);
            moved.add(target.getFileName().toString());
            return true;
        });
        if (moved.isEmpty()) {
            throw new IllegalStateException(jar.getFileName() + " has no native library to extract");
        }
        System.out.printf("%s: %s moved to %s%n", jar.getFileName(), moved, dir);
    }

    // ------------------------------------------------------------------ shrinking
    static void shrink(Path root, List<Path> jars, List<Pattern> patterns) throws Exception {
        Set<Path> targets = new HashSet<>();
        for (Pattern p : patterns) {
            targets.addAll(matching(jars, p, false)); // the shrink list applies to every image; not every image has each jar
        }
        Map<String, Path> owner = new HashMap<>(); // class name -> shrunk jar holding it
        Map<String, byte[]> bytes = new HashMap<>();
        for (Path jar : targets) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (ZipEntry e : Collections.list(zip.entries())) {
                    if (e.getName().endsWith(".class")) {
                        String name = e.getName().substring(0, e.getName().length() - 6);
                        owner.put(name, jar);
                        try (InputStream in = zip.getInputStream(e)) {
                            bytes.put(name, in.readAllBytes());
                        }
                    }
                }
            }
        }
        Deque<String> work = new ArrayDeque<>();
        Set<String> reached = new HashSet<>();
        // roots: every class that is not in a shrunk jar, in jars or loose in the directory (the application)
        for (Path jar : jars) {
            if (targets.contains(jar)) {
                continue;
            }
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (ZipEntry e : Collections.list(zip.entries())) {
                    if (e.getName().endsWith(".class")) {
                        try (InputStream in = zip.getInputStream(e)) {
                            reach(names(in.readAllBytes()), owner, reached, work);
                        }
                    }
                }
            }
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                reach(names(Files.readAllBytes(p)), owner, reached, work);
            }
        }
        while (!work.isEmpty()) {
            reach(names(bytes.get(work.pop())), owner, reached, work);
        }
        for (Path jar : targets) {
            long size = Files.size(jar);
            int removed = rewrite(jar, (name, data) -> name.endsWith(".proto")
                    || name.endsWith(".class") && !reached.contains(name.substring(0, name.length() - 6)));
            System.out.printf("%s: shrunk from %.1f MB to %.1f MB, %d entries removed%n", jar.getFileName(), size / 1048576.0,
                    Files.size(jar) / 1048576.0, removed);
        }
        verify(root, jars, reached);
    }

    static void reach(Set<String> names, Map<String, Path> owner, Set<String> reached, Deque<String> work) {
        for (String n : names) {
            if (owner.containsKey(n) && reached.add(n)) {
                work.push(n);
            }
        }
    }

    /** Every name in the constant pool that looks like a class: internal names, descriptors, and dotted names in strings. */
    static Set<String> names(byte[] c) {
        Set<String> out = new HashSet<>();
        int count = u2(c, 8);
        int pos = 10;
        for (int i = 1; i < count; i++) {
            int tag = c[pos] & 0xff;
            switch (tag) {
                case 1 -> {
                    int len = u2(c, pos + 1);
                    String s = new String(c, pos + 3, len, StandardCharsets.UTF_8); // modified UTF-8; class names are ASCII
                    Matcher m = SLASHED.matcher(s);
                    while (m.find()) {
                        out.add(m.group());
                    }
                    m = DOTTED.matcher(s);
                    while (m.find()) {
                        out.add(m.group().replace('.', '/'));
                    }
                    pos += 3 + len;
                }
                case 3, 4, 9, 10, 11, 12, 17, 18 -> pos += 5;
                case 5, 6 -> {
                    pos += 9;
                    i++; // a long or double takes two entries
                }
                case 7, 8, 16, 19, 20 -> pos += 3;
                case 15 -> pos += 4;
                default -> throw new IllegalStateException("unknown constant pool tag " + tag);
            }
        }
        return out;
    }

    static int u2(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | b[at + 1] & 0xff;
    }

    /** Loads and initialises every kept class of the shrunk jars with all jars and classes of the image. */
    static void verify(Path root, List<Path> jars, Set<String> reached) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (Path j : jars) {
            urls.add(j.toUri().toURL());
        }
        try (Stream<Path> dirs = Files.walk(root)) {
            for (Path d : dirs.filter(p -> p.endsWith("BOOT-INF/classes")).toList()) {
                urls.add(d.toUri().toURL());
            }
        }
        List<String> missing = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            for (String n : reached) {
                try {
                    Class.forName(n.replace('/', '.'), true, loader);
                } catch (ClassNotFoundException | NoClassDefFoundError e) {
                    missing.add(n + ": " + e);
                } catch (Throwable e) { // an initialiser that needs a running service is not what this checks
                    if (e.getCause() instanceof NoClassDefFoundError cause) {
                        missing.add(n + ": " + cause);
                    }
                }
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("shrinking removed classes still needed:\n" + String.join("\n", missing.subList(0, Math.min(20, missing.size()))));
        }
        System.out.printf("%d kept classes loaded and initialised%n", reached.size());
    }

    // ------------------------------------------------------------------ jar rewriting
    interface Drop {
        boolean test(String name, byte[] data) throws IOException;
    }

    /** Rewrites the jar without the entries drop selects; returns how many were dropped. */
    static int rewrite(Path jar, Drop drop) throws IOException {
        int removed = 0;
        Path out = Files.createTempFile(jar.getParent(), "trim", ".jar");
        try (ZipFile zip = new ZipFile(jar.toFile()); ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(out))) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                byte[] data;
                try (InputStream in = zip.getInputStream(entry)) {
                    data = in.readAllBytes();
                }
                if (!entry.isDirectory() && drop.test(entry.getName(), data)) {
                    removed++;
                    continue;
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(entry.getTime());
                if (entry.getMethod() == ZipEntry.STORED) { // stored entries need their sizes and checksum up front
                    CRC32 crc = new CRC32();
                    crc.update(data);
                    copy.setMethod(ZipEntry.STORED);
                    copy.setSize(data.length);
                    copy.setCompressedSize(data.length);
                    copy.setCrc(crc.getValue());
                }
                target.putNextEntry(copy);
                target.write(data);
                target.closeEntry();
            }
        }
        if (removed == 0) {
            Files.delete(out);
            return 0;
        }
        // createTempFile makes the file readable by its owner only; the image runs as user 1000 and must still read it
        Files.setPosixFilePermissions(out, Files.getPosixFilePermissions(jar));
        Files.move(out, jar, StandardCopyOption.REPLACE_EXISTING);
        return removed;
    }
}
