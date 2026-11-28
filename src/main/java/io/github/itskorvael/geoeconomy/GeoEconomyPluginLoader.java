package io.github.itskorvael.geoeconomy;

import io.papermc.paper.plugin.loader.PluginClasspathBuilder;
import io.papermc.paper.plugin.loader.PluginLoader;
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.repository.RemoteRepository;
import org.jspecify.annotations.NullMarked;

/** Supplies the SQLite JDBC driver through Paper's library loader instead of shading it. */
@NullMarked
public class GeoEconomyPluginLoader implements PluginLoader {

    /** Keep in sync with the {@code compileOnly} coordinate in build.gradle.kts. */
    private static final String SQLITE_JDBC = "org.xerial:sqlite-jdbc:3.53.4.0";

    @Override
    public void classloader(PluginClasspathBuilder classpathBuilder) {
        MavenLibraryResolver resolver = new MavenLibraryResolver();
        resolver.addRepository(new RemoteRepository.Builder(
                "central", "default", MavenLibraryResolver.MAVEN_CENTRAL_DEFAULT_MIRROR).build());
        resolver.addDependency(new Dependency(new DefaultArtifact(SQLITE_JDBC), null));
        classpathBuilder.addLibrary(resolver);
    }
}
