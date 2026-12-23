package com.melonman106.vbvclient.rpo;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.IoSupplier;

/**
 * A resource pack seen through its Respackopts rules: files whose condition is false are left out or replaced by their
 * fallback, and files with expansions get their {@code ${name}} placeholders filled in. Everything else, and everything
 * that is not client resources (data packs, the pack's root files such as pack.mcmeta and pack.png), is passed straight
 * to the pack underneath.
 *
 * <p>The pack's option files are read the first time a resource is asked for, not when the pack is opened, so merely
 * opening a pack to look at its icon costs nothing. If anything is wrong with the options the pack is served as it
 * is. The option values are read when that happens, which is once per resource reload.</p>
 */
public final class RpoPackResources implements PackResources {
    /** Files larger than this are never treated as text to expand. */
    private static final int MAX_EXPANDED_BYTES = 4 * 1024 * 1024;

    private final PackResources delegate;
    private boolean ready;
    private RpoPacks.Info info;
    private RpoRules.Bound bound;

    RpoPackResources(PackResources delegate) {
        this.delegate = delegate;
    }

    /** What was found in this pack (options, presets, problems); reads the option files on first use. */
    public synchronized RpoPacks.Info info() {
        prepare();
        return info;
    }

    private synchronized RpoRules.Bound bound() {
        prepare();
        return bound;
    }

    private void prepare() {
        if (ready) return;
        ready = true;
        try {
            info = RpoPacks.inspect(delegate);
            if (info == null) info = RpoPacks.Info.failed("no respackopts.json5");
            if (info.usable()) bound = info.pack().rules().bind(RpoPacks.env(info.values()));
        } catch (Throwable t) {
            System.err.println("[VBV rpo] the options of " + delegate.packId() + " could not be applied: " + t);
            info = RpoPacks.Info.failed("the options could not be read: " + t);
            bound = null;
        }
    }

    // ---- served as the rules say ----

    @Override
    public IoSupplier<InputStream> getResource(PackType type, Identifier location) {
        RpoRules.Bound rules = type == PackType.CLIENT_RESOURCES ? bound() : null;
        if (rules == null || rules.isEmpty()) return delegate.getResource(type, location);
        return serve(rules, location, null);
    }

    @Override
    public void listResources(PackType type, String namespace, String directory, ResourceOutput output) {
        RpoRules.Bound rules = type == PackType.CLIENT_RESOURCES ? bound() : null;
        if (rules == null || rules.isEmpty()) {
            delegate.listResources(type, namespace, directory, output);
            return;
        }
        delegate.listResources(type, namespace, directory, (id, supplier) -> {
            IoSupplier<InputStream> served = serve(rules, id, supplier);
            if (served != null) output.accept(id, served);
        });
    }

    /** What to hand out for {@code id}: nothing, the file itself, or its fallback, with expansions applied. */
    private IoSupplier<InputStream> serve(RpoRules.Bound rules, Identifier id, IoSupplier<InputStream> known) {
        String path = "assets/" + id.getNamespace() + "/" + id.getPath();
        RpoRules.Resolution resolution = rules.resolve(path);
        if (resolution.hidden()) return null;
        IoSupplier<InputStream> source;
        if (resolution.path().equals(path)) {
            source = known != null ? known : delegate.getResource(PackType.CLIENT_RESOURCES, id);
        } else {
            Identifier target = identifierOf(resolution.path());
            source = target == null ? null : delegate.getResource(PackType.CLIENT_RESOURCES, target);
        }
        if (source == null) return null;
        return rules.expands(path) ? expanded(rules, path, source) : source;
    }

    private static Identifier identifierOf(String path) {
        if (!path.startsWith("assets/")) return null;
        int slash = path.indexOf('/', "assets/".length());
        if (slash < 0) return null;
        return Identifier.tryBuild(path.substring("assets/".length(), slash), path.substring(slash + 1));
    }

    private static IoSupplier<InputStream> expanded(RpoRules.Bound rules, String path, IoSupplier<InputStream> source) {
        return () -> {
            byte[] bytes;
            try (InputStream in = source.get()) {
                bytes = RpoPacks.readBytes(in, MAX_EXPANDED_BYTES);
            }
            if (bytes == null) return source.get(); // too large to be text with placeholders
            String text = new String(bytes, StandardCharsets.UTF_8);
            return new ByteArrayInputStream(rules.expand(path, text).getBytes(StandardCharsets.UTF_8));
        };
    }

    // ---- passed through ----

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        return delegate.getRootResource(path);
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        return delegate.getNamespaces(type);
    }

    @Override
    public <T> T getMetadataSection(MetadataSectionType<T> serializer) throws IOException {
        return delegate.getMetadataSection(serializer);
    }

    @Override
    public PackLocationInfo location() {
        return delegate.location();
    }

    @Override
    public void close() {
        delegate.close();
    }
}
