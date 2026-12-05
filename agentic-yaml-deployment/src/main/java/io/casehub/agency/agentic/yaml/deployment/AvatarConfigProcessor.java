package io.casehub.agency.core.yaml.deployment;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.jackson.YamlMappers;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.runtime.RuntimeValue;
import jakarta.inject.Singleton;

import static io.quarkus.deployment.annotations.ExecutionTime.STATIC_INIT;

public class AvatarConfigProcessor {

    private static final ObjectMapper JSON = new ObjectMapper();

    @BuildStep
    @Record(STATIC_INIT)
    SyntheticBeanBuildItem registerAvatarConfig(
            io.casehub.agency.core.yaml.runtime.AvatarRecorder recorder,
            AvatarConfigBuildItem avatarConfig) throws com.fasterxml.jackson.core.JsonProcessingException {
        if (avatarConfig.definition() == null) {
            return null;
        }
        String json = JSON.writeValueAsString(avatarConfig.definition());
        RuntimeValue<io.casehub.agency.core.yaml.runtime.AvatarConfigBean> rv =
                recorder.createAvatarConfigBean(avatarConfig.definition(), json);
        return SyntheticBeanBuildItem.configure(io.casehub.agency.core.yaml.runtime.AvatarConfigBean.class)
                                     .scope(Singleton.class)
                                     .runtimeValue(rv)
                                     .done();
    }

    @BuildStep
    AdditionalBeanBuildItem registerAvatarResource(AvatarConfigBuildItem avatarConfig) {
        if (avatarConfig.definition() == null) {
            return null;
        }
        return AdditionalBeanBuildItem.unremovableOf(io.casehub.agency.core.yaml.runtime.AvatarConfigResource.class);
    }
}
