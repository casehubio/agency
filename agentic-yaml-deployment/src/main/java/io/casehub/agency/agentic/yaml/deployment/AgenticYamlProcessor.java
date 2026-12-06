package io.casehub.agency.agentic.yaml.deployment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.casehub.agency.agentic.yaml.topology.HiveTopologyCompiler;
import io.casehub.agency.agentic.yaml.runtime.AgencySpecsBean;
import io.casehub.agency.agentic.yaml.runtime.AgencySpecsResource;
import io.casehub.agency.agentic.yaml.runtime.AgenticRecorder;
import io.casehub.agency.agentic.yaml.spec.PatternDefinition;
import io.casehub.agency.agentic.yaml.spec.TopologySpec;
import io.casehub.agency.agentic.yaml.spec.world.WorldDefinition;
import io.casehub.yaml.jackson.YamlMappers;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.HotDeploymentWatchedFileBuildItem;
import io.quarkus.runtime.RuntimeValue;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

import static io.quarkus.deployment.annotations.ExecutionTime.RUNTIME_INIT;
import static io.quarkus.deployment.annotations.ExecutionTime.STATIC_INIT;

public class AgenticYamlProcessor {

    private static final String AGENTIC_YAML_PATH = "META-INF/agentic/";
    private static final ObjectMapper YAML = YamlMappers.create()
            .registerModule(new JavaTimeModule());
    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule());


    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem("casehub-agentic-yaml");
    }

    @BuildStep
    List<HotDeploymentWatchedFileBuildItem> watchYamlFiles() {
        return List.of(new HotDeploymentWatchedFileBuildItem(AGENTIC_YAML_PATH));
    }

    @BuildStep
    AgenticPatternsBuildItem discoverAndValidatePatterns() throws IOException {
        var              patterns  = new ArrayList<io.casehub.agency.agentic.yaml.spec.PatternDefinition>();
        ClassLoader      cl        = Thread.currentThread().getContextClassLoader();
        Enumeration<URL> resources = cl.getResources(AGENTIC_YAML_PATH);

        while (resources.hasMoreElements()) {
            URL dir = resources.nextElement();
            if ("file".equals(dir.getProtocol())) {
                try {
                    var path = Path.of(dir.toURI());
                    if (Files.isDirectory(path)) {
                        try (var files = Files.list(path)) {
                            files.filter(f -> {
                                     var name = f.toString();
                                     return name.endsWith(".yaml") || name.endsWith(".yml");
                                 })
                                 .forEach(f -> {
                                     try (InputStream in = Files.newInputStream(f)) {
                                         var spec = YAML.readValue(in, io.casehub.agency.agentic.yaml.spec.PatternDefinition.class);
                                         patterns.add(spec);
                                     } catch (IOException e) {
                                         throw new RuntimeException(
                                                 "Failed to parse agentic YAML: " + f, e);
                                     }
                                 });
                        }
                    }
                } catch (URISyntaxException e) {
                    throw new IOException("Invalid URI for resource: " + dir, e);
                }
            } else if ("jar".equals(dir.getProtocol())) {
                var jarConn = (java.net.JarURLConnection) dir.openConnection();
                var jarFile = jarConn.getJarFile();
                var prefix  = jarConn.getEntryName();
                jarFile.stream()
                       .filter(e -> e.getName().startsWith(prefix)
                                    && (e.getName().endsWith(".yaml") || e.getName().endsWith(".yml"))
                                    && !e.isDirectory())
                       .forEach(entry -> {
                           try (InputStream in = jarFile.getInputStream(entry)) {
                               patterns.add(YAML.readValue(in, io.casehub.agency.agentic.yaml.spec.PatternDefinition.class));
                           } catch (IOException e) {
                               throw new RuntimeException("Failed to parse agentic YAML from JAR: " + entry.getName(), e);
                           }
                       });
            }
        }

        return new AgenticPatternsBuildItem(patterns);
    }

    @BuildStep
    WorldConfigBuildItem discoverWorldConfig() throws IOException {
        ClassLoader cl       = Thread.currentThread().getContextClassLoader();
        URL         resource = cl.getResource("META-INF/world.yaml");
        if (resource == null) {resource = cl.getResource("META-INF/world.yml");}
        if (resource == null) {return new WorldConfigBuildItem(null);}
        try (InputStream in = resource.openStream()) {
            var definition = YAML.readValue(in, WorldDefinition.class);
            return new WorldConfigBuildItem(definition);
        }
    }

    @BuildStep
    PromptOptimisationBuildItem discoverPromptOptimisationConfig() throws IOException {
        ClassLoader cl       = Thread.currentThread().getContextClassLoader();
        URL         resource = cl.getResource("META-INF/prompt-optimisation.yaml");
        if (resource == null) {
            resource = cl.getResource("META-INF/prompt-optimisation.yml");
        }
        if (resource == null) {return new PromptOptimisationBuildItem(null);}
        try (InputStream in = resource.openStream()) {
            var definition = YAML.readValue(in,
                                            io.casehub.agency.agentic.yaml.spec.PromptOptimisationDefinition.class);
            return new PromptOptimisationBuildItem(definition);
        }
    }


    @BuildStep
    CognitionConfigBuildItem discoverCognitionConfig() throws IOException {
        ClassLoader cl       = Thread.currentThread().getContextClassLoader();
        URL         resource = cl.getResource("META-INF/cognition.yaml");
        if (resource == null) {resource = cl.getResource("META-INF/cognition.yml");}
        if (resource == null) {return new CognitionConfigBuildItem(null);}
        try (InputStream in = resource.openStream()) {
            var definition = YAML.readValue(in, io.casehub.agency.agentic.yaml.spec.cognition.CognitionDefinition.class);
            return new CognitionConfigBuildItem(definition);
        }
    }

    @BuildStep
    AvatarConfigBuildItem discoverAvatarConfig() throws IOException {
        ClassLoader cl       = Thread.currentThread().getContextClassLoader();
        URL         resource = cl.getResource("META-INF/avatar.yaml");
        if (resource == null) {
            resource = cl.getResource("META-INF/avatar.yml");
        }
        if (resource == null) {
            return new AvatarConfigBuildItem(null);
        }
        try (InputStream in = resource.openStream()) {
            var definition = YAML.readValue(in, io.casehub.agency.agentic.yaml.spec.AvatarDefinition.class);
            return new AvatarConfigBuildItem(definition);
        }
    }


    @BuildStep
    TopologyBuildItem extractTopologies(AgenticPatternsBuildItem patterns) {
        var hiveSpecs = patterns.patterns().stream()
                .filter(p -> p instanceof PatternDefinition.Swarm s
                        && s.topology() instanceof TopologySpec.Hive)
                .map(p -> (TopologySpec.Hive)
                        ((PatternDefinition.Swarm) p).topology())
                .toList();
        var distributedSpecs = patterns.patterns().stream()
                .filter(p -> p instanceof PatternDefinition.Swarm s
                        && s.topology() instanceof TopologySpec.Distributed)
                .map(p -> (TopologySpec.Distributed)
                        ((PatternDefinition.Swarm) p).topology())
                .toList();
        return new TopologyBuildItem(hiveSpecs, distributedSpecs);
    }

    @BuildStep
    @Record(RUNTIME_INIT)
    List<SyntheticBeanBuildItem> registerHiveTopologies(
            AgenticRecorder recorder,
            TopologyBuildItem topologies) {
        return topologies.hiveTopologies().stream()
                         .map(spec -> {
                             RuntimeValue<HiveTopologyCompiler.CompiledHive> rv =
                                     recorder.compileHiveTopology(spec);
                             return SyntheticBeanBuildItem
                                            .configure(HiveTopologyCompiler.CompiledHive.class)
                                            .scope(Singleton.class)
                                            .runtimeValue(rv)
                                            .done();
                         })
                         .toList();
    }

    @BuildStep
    @Record(RUNTIME_INIT)
    List<SyntheticBeanBuildItem> registerDistributedTopologies(
            AgenticRecorder recorder,
            TopologyBuildItem topologies) {
        return topologies.distributedTopologies().stream()
                         .map(spec -> {
                             RuntimeValue<io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler.CompiledDistributed> rv =
                                     recorder.compileDistributedTopology(spec);
                             return SyntheticBeanBuildItem
                                            .configure(io.casehub.agency.agentic.yaml.topology.DistributedTopologyCompiler.CompiledDistributed.class)
                                            .scope(Singleton.class)
                                            .runtimeValue(rv)
                                            .done();
                         })
                         .toList();
    }


    @BuildStep
    @Record(STATIC_INIT)
    SyntheticBeanBuildItem registerSpecsBean(
            AgenticRecorder recorder,
            AgenticPatternsBuildItem patterns,
            CognitionConfigBuildItem cognition,
            PromptOptimisationBuildItem promptOpt,
            WorldConfigBuildItem world) throws Exception {

        ObjectNode root = JSON.createObjectNode();

        if (patterns.patterns().isEmpty()) {
            root.putNull("patterns");
        } else {
            ArrayNode arr = root.putArray("patterns");
            for (var p : patterns.patterns()) {
                arr.add(JSON.valueToTree(p));
            }
        }

        root.set("cognition", cognition.definition() != null
                              ? JSON.valueToTree(cognition.definition()) : root.nullNode());
        root.set("promptOptimisation", promptOpt.definition() != null
                                       ? JSON.valueToTree(promptOpt.definition()) : root.nullNode());
        root.set("world", world.definition() != null
                          ? JSON.valueToTree(world.definition()) : root.nullNode());

        String json = JSON.writeValueAsString(root);

        RuntimeValue<AgencySpecsBean> runtimeValue = recorder.createSpecsBean(json);
        return SyntheticBeanBuildItem.configure(AgencySpecsBean.class)
                                     .scope(ApplicationScoped.class)
                                     .runtimeValue(runtimeValue)
                                     .done();
    }

    @BuildStep
    AdditionalBeanBuildItem registerSpecsResource() {
        return AdditionalBeanBuildItem.unremovableOf(AgencySpecsResource.class);
    }

}
