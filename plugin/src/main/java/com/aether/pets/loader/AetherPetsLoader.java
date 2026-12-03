package com.aether.pets.loader;

import com.aether.database.DatabaseMavenArtifacts;
import com.aether.runtime.loader.AbstractAetherPluginLoader;
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver;

/**
 * Paper PluginLoader used by the {@code -slim} distribution of AetherPets.
 */
@SuppressWarnings("UnstableApiUsage")
public final class AetherPetsLoader extends AbstractAetherPluginLoader {

    @Override
    protected void configureLibraries(MavenLibraryResolver resolver) {
        addArtifactExcludingSlf4j(resolver, DatabaseMavenArtifacts.HIKARI);
        addArtifacts(resolver, DatabaseMavenArtifacts.STANDARD_SQL_DRIVERS);
    }
}
