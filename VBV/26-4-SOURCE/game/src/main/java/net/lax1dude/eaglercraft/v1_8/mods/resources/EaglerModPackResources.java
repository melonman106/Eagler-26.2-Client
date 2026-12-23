package net.lax1dude.eaglercraft.v1_8.mods.resources;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.jspecify.annotations.Nullable;

/** A sealed client resource pack backed by the validated injected-package registry. */
final class EaglerModPackResources implements PackResources {
    private final PackLocationInfo location;
    private final EaglerModResourceSnapshot snapshot;
    private @Nullable ResourceMetadata parsedMetadata;

    EaglerModPackResources(PackLocationInfo location, EaglerModResourceSnapshot snapshot) {
        this.location = location;
        this.snapshot = snapshot;
    }

    @Override
    public PackLocationInfo location() {
        return this.location;
    }

    @Override
    public @Nullable IoSupplier<InputStream> getRootResource(String... path) {
        if (path.length == 0) return null;
        EaglerModResourceSnapshot.ResourceRef ref = this.snapshot.rootResources.get(String.join("/", path));
        return ref == null ? null : () -> ref.open(this.snapshot.packHandle);
    }

    @Override
    public @Nullable IoSupplier<InputStream> getResource(PackType type, Identifier location) {
        if (type != PackType.CLIENT_RESOURCES) return null;
        EaglerModResourceSnapshot.ResourceRef ref = this.snapshot.resources.get(location);
        return ref == null ? null : () -> ref.open(this.snapshot.packHandle);
    }

    @Override
    public void listResources(PackType type, String namespace, String directory, PackResources.ResourceOutput output) {
        if (type != PackType.CLIENT_RESOURCES || !this.snapshot.namespaces.contains(namespace)) return;
        String prefix = directory.isEmpty() ? "" : directory + "/";
        this.snapshot.resources.forEach((id, ref) -> {
            if (id.getNamespace().equals(namespace)
                    && (directory.isEmpty() || id.getPath().equals(directory) || id.getPath().startsWith(prefix))) {
                output.accept(id, () -> ref.open(this.snapshot.packHandle));
            }
        });
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return type == PackType.CLIENT_RESOURCES ? this.snapshot.namespaces : Set.of();
    }

    @Override
    public <T> @Nullable T getMetadataSection(MetadataSectionType<T> metadataSerializer) throws IOException {
        if (this.parsedMetadata == null) {
            IoSupplier<InputStream> root = this.getRootResource("pack.mcmeta");
            if (root == null) return null;
            try (InputStream in = root.get()) {
                this.parsedMetadata = ResourceMetadata.fromJsonStream(in);
            }
        }
        return this.parsedMetadata.getSection(metadataSerializer).orElse(null);
    }

    @Override
    public void close() {
        // The sealed registry and lazy byte caches live for the injected client's lifetime.
    }
}
