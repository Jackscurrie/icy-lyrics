package com.icy.lyrics.buildlogic;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.attributes.Attribute;
import org.gradle.api.artifacts.type.ArtifactTypeDefinition;

/** Selects the audited DataStore AAR with its obsolete native binary removed. */
public final class DatastoreNativePlugin implements Plugin<Project> {
    static final Attribute<Boolean> REBUILT_COUNTER =
            Attribute.of("com.icy.lyrics.datastore.rebuilt-counter", Boolean.class);

    @Override public void apply(Project project) {
        project.getDependencies().getArtifactTypes().maybeCreate("aar")
                .getAttributes().attribute(REBUILT_COUNTER, false);
        project.getDependencies().registerTransform(DatastoreNativeTransform.class, spec -> {
            spec.getFrom().attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
                    .attribute(REBUILT_COUNTER, false);
            spec.getTo().attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
                    .attribute(REBUILT_COUNTER, true);
        });
        project.getConfigurations().configureEach(configuration -> {
            if (configuration.isCanBeResolved()) {
                configuration.getAttributes().attribute(REBUILT_COUNTER, true);
            }
        });
    }
}
