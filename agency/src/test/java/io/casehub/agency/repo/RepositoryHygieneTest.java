package io.casehub.agency.repo;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Guards the repository itself rather than any one class: what is tracked, what the workflows
 * build, and whether the top-level documents still name the modules that exist.
 *
 * <p>Each check corresponds to a finding in casehubio/agency#558. The checks read the working
 * tree and {@code git ls-files}; outside a git checkout (a source archive, say) they are skipped.
 */
class RepositoryHygieneTest {

    private static final Pattern MODULE = Pattern.compile("<module>([^<]+)</module>");
    private static final Pattern PROJECT_LIST = Pattern.compile("-pl\\s+([\\w.,:/-]+)");
    private static final Pattern PATH_FILTER = Pattern.compile("'([\\w./-]+)/\\*\\*'");

    private static Path root;
    private static List<String> tracked;
    private static Set<String> modules;

    @BeforeAll
    static void locateRepository() throws Exception {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve(".git"))) {
            dir = dir.getParent();
        }
        assumeTrue(dir != null, "not inside a git checkout");
        root = dir;

        Process git;
        try {
            git = new ProcessBuilder("git", "ls-files").directory(root.toFile()).start();
        } catch (IOException e) {
            assumeTrue(false, "git is not available: " + e.getMessage());
            return;
        }
        String out = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assumeTrue(git.waitFor() == 0, "git ls-files failed");
        tracked = out.lines().toList();

        modules = new TreeSet<>();
        Matcher m = MODULE.matcher(Files.readString(root.resolve("pom.xml")));
        while (m.find()) {
            modules.add(m.group(1));
        }
        assertThat(modules).as("modules declared in the root pom").isNotEmpty();
    }

    // --- G1: tracked artefacts ---------------------------------------------------------------

    @Test
    void noDebugScreenshotsAreTrackedAtTheRepositoryRoot() {
        assertThat(tracked.stream().filter(f -> !f.contains("/") && f.endsWith(".png")))
                .as("PNG files tracked at the repository root")
                .isEmpty();
    }

    @Test
    void noBuildOrToolOutputIsTracked() {
        assertThat(tracked.stream().filter(f -> f.startsWith("node_modules/")
                        || f.startsWith(".build/")
                        || f.endsWith(".tgz")
                        || f.endsWith("/pipeline.state")
                        || f.equals("pipeline.state")))
                .as("tracked build output, tool caches, package tarballs and pipeline state")
                .isEmpty();
    }

    // --- G7: one plans directory -------------------------------------------------------------------

    @Test
    void plansLiveOnlyUnderDocs() {
        assertThat(tracked.stream().filter(f -> f.startsWith("plans/")))
                .as("plans tracked at the repository root instead of docs/plans")
                .isEmpty();
    }

    // --- G2: workflows name modules that exist --------------------------------------------------

    @Test
    void workflowsOnlyBuildModulesThatExist() throws IOException {// Checked against the root pom, not the file system: a removed module can leave an untracked
// directory (a stale target/) behind, and that must not make the workflow look valid.
        List<String> unknown = new ArrayList<>();
        for (Path workflow : workflows()) {
            Matcher m = PROJECT_LIST.matcher(Files.readString(workflow));
            while (m.find()) {
                for (String module : m.group(1).split(",")) {
                    if (!modules.contains(module)) {
                        unknown.add(workflow.getFileName() + ": -pl " + module);
                    }
                }
            }
        }
        assertThat(unknown).as("workflow -pl arguments naming a module the root pom does not declare").isEmpty();
    }

    @Test
    void workflowPathFiltersPointAtDirectoriesThatExist() throws IOException {
        List<String> unknown = new ArrayList<>();
        for (Path workflow : workflows()) {
            Matcher m = PATH_FILTER.matcher(Files.readString(workflow));
            while (m.find()) {
                String prefix = m.group(1) + "/";
                String entry = workflow.getFileName() + ": " + m.group(1) + "/**";
                if (tracked.stream().noneMatch(f -> f.startsWith(prefix))) {
                    unknown.add(entry);
                }
            }
        }
        assertThat(unknown).as("workflow path filters matching no tracked file").isEmpty();
    }

    // --- G3: main is tested before it is published ---------------------------------------------

    @Test
    void publishWorkflowNeverDeploysWithoutRunningTheTests() throws IOException {
        String publish = Files.readString(root.resolve(".github/workflows/publish.yml"));
        assertThat(publish).as("publish.yml has a deploy step").contains("mvn --batch-mode deploy");

// Walk the steps in order. A step that runs the tests and is not limited to pull requests
// must come before the step that deploys.
        boolean tested           = false;
        boolean deployedUntested = false;
        for (String step : publish.split("(?m)^ +- name: ")) {
            boolean pullRequestOnly = step.contains("github.event_name == 'pull_request'");
            boolean runsTests = (step.contains("mvn --batch-mode install") || step.contains("mvn --batch-mode verify"))
                                && !step.contains("-DskipTests");
            if (runsTests && !pullRequestOnly) {
                tested = true;
            }
            if (step.contains("mvn --batch-mode deploy") && !tested) {
                deployedUntested = true;
            }
        }
        assertThat(deployedUntested)
                .as("the deploy step runs before any test-running step that applies to pushes")
                .isFalse();
    }

    // --- G4, G8-G10: nothing still treats speech-sherpa as part of this repository --------------

    // G6: casehub-parent manages mvel3 for the whole platform; a second pin here can only drift.
    @Test
    void mvelVersionIsLeftToTheParentPom() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String file : tracked) {
            if (file.endsWith("pom.xml") && Files.readString(root.resolve(file))
                    .matches("(?s).*<artifactId>mvel3</artifactId>\\s*<version>.*")) {
                offenders.add(file);
            }
        }
        assertThat(offenders).as("poms that pin an mvel3 version themselves").isEmpty();
    }

    @Test
    void noPomDependsOnTheRemovedSpeechSherpaModule() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String file : tracked) {
            if (file.endsWith("pom.xml")
                    && Files.readString(root.resolve(file)).contains("<artifactId>casehub-agency-speech-sherpa</artifactId>")) {
                offenders.add(file);
            }
        }
        assertThat(offenders).as("poms depending on casehub-agency-speech-sherpa").isEmpty();
    }

    @Test
    void topLevelDocumentsDoNotDescribeSpeechSherpaAsAModuleOfThisRepository() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String doc : List.of("CLAUDE.md", "README.md", "ARC42STORIES.MD", "docs/guides/consumer-guide.md",
                "docs/guides/contributor-guide.md")) {
            String text = Files.readString(root.resolve(doc));
            if (text.contains("casehub-agency-speech-sherpa") || text.contains("speech-sherpa/src/")) {
                offenders.add(doc);
            }
        }
        assertThat(offenders).as("documents still describing a speech-sherpa module here").isEmpty();
    }

    @Test
    void claudeMdNamesEveryModule() throws IOException {
        String claudeMd = Files.readString(root.resolve("CLAUDE.md"));
        assertThat(modules.stream().filter(module -> !claudeMd.contains("`" + module + "`")
                        && !claudeMd.contains("`" + module + "/")))
                .as("modules in the root pom that CLAUDE.md never mentions")
                .isEmpty();
    }

    @Test
    void allDeploymentModulesHaveExtensionProperties() throws IOException {
        var runtimeModules = java.util.Map.of(
                "annotations/runtime", "casehub-agency-annotations-deployment",
                "agentic-yaml", "casehub-agency-agentic-yaml-deployment",
                "summarisation-yaml", "casehub-agency-summarisation-yaml-deployment",
                "speech-ws", "casehub-agency-speech-deployment"
                                             );
        for (var entry : runtimeModules.entrySet()) {
            var propsPath = root.resolve(entry.getKey())
                                .resolve("src/main/resources/META-INF/quarkus-extension.properties");
            assertThat(propsPath)
                    .as("Extension properties for %s", entry.getKey())
                    .exists()
                    .content().contains("deployment-artifact=io.casehub:" + entry.getValue());
        }
    }


    // --- G11: the demo serves only what the demo needs ------------------------------------------

    @Test
    void speechDemoDoesNotServeDevelopmentAssets() {
        String served = "speech-demo/src/main/resources/META-INF/resources/";
        assertThat(tracked.stream().filter(f -> f.startsWith(served)).filter(f -> f.endsWith(".py")
                        || f.endsWith(".fbx")
                        || f.endsWith("retarget.mjs")
                        || f.endsWith("-test.html")
                        || f.endsWith("cc0-preview.html")
                        || f.endsWith("m2m-refs.html")))
                .as("authoring scripts, source animation files and test pages served as static resources")
                .isEmpty();
    }

    private static List<Path> workflows() throws IOException {
        try (Stream<Path> files = Files.list(root.resolve(".github/workflows"))) {
            return files.filter(f -> f.toString().endsWith(".yml")).sorted().toList();
        }
    }
}
