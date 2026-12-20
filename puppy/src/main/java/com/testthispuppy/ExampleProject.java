package com.testthispuppy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Optional;

/** Finds only the bundled local demonstration, including when Maven starts from a different directory. */
final class ExampleProject {
    private ExampleProject() {}

    static Optional<Path> sampleRoot() {
        var candidates = new ArrayList<Path>();
        candidates.add(Path.of(System.getProperty("user.dir")));
        try { candidates.add(Path.of(ExampleProject.class.getProtectionDomain().getCodeSource().getLocation().toURI())); }
        catch (Exception ignored) {}
        for (Path candidate : candidates) {
            Optional<Path> found = locate(candidate);
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }

    static Optional<Path> locate(Path startingAt) {
        Path current = startingAt.toAbsolutePath().normalize();
        for (int i = 0; i < 8 && current != null; i++, current = current.getParent()) {
            Path sample = current.resolve("examples/puppy-sample");
            if (Files.isRegularFile(current.resolve("puppy/pom.xml"))
                    && Files.isRegularFile(sample.resolve("buggy-app/package.json"))
                    && Files.isRegularFile(sample.resolve("passing-app/package.json"))) return Optional.of(sample);
        }
        return Optional.empty();
    }
}

