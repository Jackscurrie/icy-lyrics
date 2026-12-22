package com.icy.lyrics.buildlogic;

import java.io.File;
import java.io.IOException;
import org.gradle.api.artifacts.transform.CacheableTransform;
import org.gradle.api.artifacts.transform.InputArtifact;
import org.gradle.api.artifacts.transform.TransformAction;
import org.gradle.api.artifacts.transform.TransformOutputs;
import org.gradle.api.artifacts.transform.TransformParameters;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;

/** Does not modify project AARs or any other dependency; see DatastoreCounterAar. */
@CacheableTransform
public abstract class DatastoreNativeTransform implements TransformAction<TransformParameters.None> {
    @InputArtifact @PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract Provider<FileSystemLocation> getInputArtifact();

    @Override public void transform(TransformOutputs outputs) {
        File original = getInputArtifact().get().getAsFile();
        try {
            if (!DatastoreCounterAar.containsDatastoreClasses(original)) {
                outputs.file(original);
                return;
            }
            File target = outputs.file("datastore-core-1.2.0-rebuilt-counter.aar");
            DatastoreCounterAar.stripVerifiedOriginal(original, target);
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot safely replace DataStore's native counter: " + original, exception);
        }
    }
}
