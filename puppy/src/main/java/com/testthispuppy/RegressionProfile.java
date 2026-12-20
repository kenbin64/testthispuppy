package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Metadata to refuse comparisons with different scopes, settings or recognized test definitions.
 * No source content is placed in the profile. Hashes are coverage guards, not proof of test quality. */
final class RegressionProfile {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> EXCLUDE = Set.of(".git","node_modules","target","bin","obj","dist","build","vendor",".venv","venv","coverage","puppy-check");
    private static final Set<String> TEST_DIR = Set.of("test","tests","__tests__","spec","specs");
    private static final Set<String> MANIFESTS = Set.of("pom.xml","package.json","pyproject.toml","pytest.ini","setup.cfg","tsconfig.json");
    private RegressionProfile() {}

    static ObjectNode configuration(WebRunChecks.Request req, String label, JsonNode raw) {
        ObjectNode result=JSON.createObjectNode().put("kind",req.kind()).put("label",label).put("language",req.language())
                .put("module",req.module()).put("level",req.level()).put("repeat",req.repeat()).put("expected",req.expected());
        var checks=result.putArray("checks");
        req.checks().stream().filter(c -> !c.equals("regression")).forEach(checks::add);
        if (raw.has("browser")) result.put("browserPlanSha256",HeadlessRun.sha256(raw.path("browser").toString().getBytes(StandardCharsets.UTF_8)));
        if (raw.has("capsule")) result.put("capsulePlanSha256",HeadlessRun.sha256(raw.path("capsule").toString().getBytes(StandardCharsets.UTF_8)));
        if (raw.has("api")) result.put("apiPlanSha256",HeadlessRun.sha256(raw.path("api").toString().getBytes(StandardCharsets.UTF_8)));
        if (raw.has("unitCases")) result.put("unitCasePlanSha256",HeadlessRun.sha256(raw.path("unitCases").toString().getBytes(StandardCharsets.UTF_8)));
        if (req.kind().equals("project") && req.checks().contains("unit") && !raw.has("unitCases")) {
            try {
                List<String> entries = recognized(req.source());
                result.put("testFiles",entries.size()).put("testSourceFingerprint",HeadlessRun.sha256(String.join("\n",entries).getBytes(StandardCharsets.UTF_8)));
            } catch(IOException incomplete) { result.put("testSourceFingerprint","unavailable"); }
        }
        return result;
    }

    private static List<String> recognized(Path root) throws IOException {
        root = root.toRealPath();
        final Path base = root;
        var files = new ArrayList<String>();
        long[] total={0};
        Files.walkFileTree(base,new SimpleFileVisitor<Path>(){
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException{
                if(!dir.equals(base) && EXCLUDE.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT)))return FileVisitResult.SKIP_SUBTREE;
                if(!dir.toRealPath().startsWith(base))return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs)throws IOException{
                if(!attrs.isRegularFile()||!file.toRealPath().startsWith(base))return FileVisitResult.CONTINUE;
                Path rel=base.relativize(file);
                String name=file.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean inTests=false;
                for(Path part:rel)if(TEST_DIR.contains(part.toString().toLowerCase(Locale.ROOT)))inTests=true;
                boolean source=name.matches(".*\\.(?:java|kt|cs|py|js|cjs|mjs|ts|tsx|jsx|go|xml|json|yaml|yml|txt)$");
                boolean named=name.matches(".*(?:test|tests|spec)\\.(?:java|kt|cs)$")||name.contains(".test.")||name.contains(".spec.")
                        ||name.startsWith("test_")||name.endsWith("_test.py")||name.endsWith("_test.go");
                if (!(MANIFESTS.contains(name)||name.endsWith(".csproj")||source&&(inTests||named)))return FileVisitResult.CONTINUE;
                if(files.size()>=2000||attrs.size()>1024*1024||(total[0]+=attrs.size())>20L*1024*1024)
                    throw new IOException("Recognized test-source fingerprint exceeds limits.");
                byte[] bytes;
                try(var in=Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)){bytes=in.readNBytes(1024*1024+1);}
                if(bytes.length>1024*1024)throw new IOException("File grew during fingerprint.");
                files.add(rel.toString().replace('\\','/')+":"+HeadlessRun.sha256(bytes));
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(String::compareTo);
        return List.copyOf(files);
    }
}
