package com.eurobuddha.minimacore.integrated;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

/** 2.2.196 (review #12): every bundled app's open-the-node button opens the app it runs in (the host is the node).
 *  A fixed package (an old bear's, or Pandamonium's) opened another installed node app, or nothing. */
public class IntegratedLaunchTargetTest {
    private static final Pattern LAUNCH = Pattern.compile("getLaunchIntentForPackage\\(([^)]*)\\)");

    @Test public void openNodeButtonsOpenThisApp() throws IOException {
        Path root = Paths.get("..", "integrated");
        if (!Files.isDirectory(root)) root = Paths.get("integrated");
        assertTrue("integrated/ not found from " + Paths.get("").toAbsolutePath(), Files.isDirectory(root));
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java") && f.toString().contains("src" + java.io.File.separator + "main"))::iterator) {
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    Matcher m = LAUNCH.matcher(line);
                    if (!m.find()) continue;
                    String arg = m.group(1).trim();
                    if (arg.equals("getPackageName()") || arg.endsWith(".getPackageName()")) continue;
                    if (line.contains("== null)")) continue;   // a fallback after this app's own launcher
                    if (arg.matches("NODE_PKG|NODE_PACKAGE|\"[a-z.]+\"")) bad.add(p + ": " + line.trim());
                }
            }
        }
        assertTrue("open-node buttons with a fixed package: " + bad, bad.isEmpty());
    }
}
