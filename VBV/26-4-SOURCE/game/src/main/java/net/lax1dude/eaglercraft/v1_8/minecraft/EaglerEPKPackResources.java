package net.lax1dude.eaglercraft.v1_8.minecraft;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.FixedPathPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackMetadataResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.jspecify.annotations.Nullable;

/**
 * The built-in "vanilla" pack served from the in-RAM EPK
 * asset map instead of classpath paths (TeaVM bundles no classpath resources, so
 * the .mcassetsroot probe in VanillaPackResourcesBuilder finds nothing on web).
 *
 * The map is the PlatformAssets store (assets.epk decompressed at boot): keys are
 * paths relative to game/src/main/resources with NO leading slash, e.g.
 * "assets/minecraft/textures/gui/title/minecraft.png", "pack.png", "version.json".
 * Extends VanillaPackResources so ClientPackSource / BuiltInPackSource keep their
 * exact types; the inherited resource supplier, resource manager and full-resource
 * accessors are overridden to serve the EPK map.
 */
public class EaglerEPKPackResources extends VanillaPackResources implements PackResources {

	private final PackLocationInfo location;
	private final ResourceMetadata metadata;
	private final Set<String> namespaces;
	private final Map<String, byte[]> assets;

	/**
	 * Retain the pack's built-in namespaces and expose any additional namespaces
	 * present below the selected EPK root (assets/ or data/).
	 */
	public static Set<String> discoverNamespaces(final PackType type, final Set<String> builtInNamespaces,
			final Map<String, byte[]> assets) {
		Set<String> namespaces = new HashSet<>(builtInNamespaces);
		String root = type.getDirectory() + "/";
		for (String key : assets.keySet()) {
			if (key.startsWith(root)) {
				int namespaceEnd = key.indexOf('/', root.length());
				if (namespaceEnd > root.length()) {
					String namespace = key.substring(root.length(), namespaceEnd);
					if (Identifier.tryBuild(namespace, "namespace_probe") != null) {
						namespaces.add(namespace);
					}
				}
			}
		}
		return Set.copyOf(namespaces);
	}

	public EaglerEPKPackResources(final PackLocationInfo location, final ResourceMetadata metadata, final Set<String> namespaces,
			final Map<String, byte[]> assets) {
		super(new FixedPathPackResources.Builder().build(location), List.of());
		this.location = location;
		this.metadata = metadata;
		this.namespaces = namespaces;
		this.assets = assets;
	}

	private IoSupplier<InputStream> supplierFor(final String key) {
		final byte[] data = this.assets.get(key);
		if (data == null) {
			return null;
		}
		return () -> new ByteArrayInputStream(data);
	}

	@Override
	public PackLocationInfo location() {
		return this.location;
	}

	@Override
	public IoSupplier<InputStream> getRootResource(final String... path) {
		return this.supplierFor(String.join("/", path));
	}

	@Override
	public <T> @Nullable T getMetadataSection(final MetadataSectionType<T> metadataSerializer) throws IOException {
		IoSupplier<InputStream> root = this.getRootResource("pack.mcmeta");
		if (root != null) {
			try (InputStream in = root.get()) {
				Optional<T> section = ResourceMetadata.fromJsonStream(in).getSection(metadataSerializer);
				if (section.isPresent()) {
					return section.get();
				}
			}
		}
		return this.metadata.getSection(metadataSerializer).orElse(null);
	}

	@Override
	public IoSupplier<InputStream> getResource(final PackType type, final Identifier location) {
		return this.supplierFor(type.getDirectory() + "/" + location.getNamespace() + "/" + location.getPath());
	}

	@Override
	public void listResources(final PackType type, final String namespace, final String directory, final PackResources.ResourceOutput output) {
		String nsPrefix = type.getDirectory() + "/" + namespace + "/";
		String prefix = directory.isEmpty() ? nsPrefix : nsPrefix + directory + "/";
		for (Map.Entry<String, byte[]> entry : this.assets.entrySet()) {
			String key = entry.getKey();
			if (key.startsWith(prefix)) {
				String path = key.substring(nsPrefix.length());
				Identifier id = Identifier.tryBuild(namespace, path);
				if (id != null) {
					final byte[] data = entry.getValue();
					output.accept(id, () -> new ByteArrayInputStream(data));
				}
			}
		}
	}

	@Override
	public Set<String> getNamespaces(final PackType type) {
		return this.namespaces;
	}

	@Override
	public void close() {
	}

	@Override
	public PackResources fullResources() {
		return this;
	}

	@Override
	public Pack.ResourcesSupplier asResourcesSupplier() {
		return new Pack.ResourcesSupplier() {
			@Override
			public PackMetadataResources openMetadata(final PackLocationInfo ignored) {
				return EaglerEPKPackResources.this;
			}

			@Override
			public Stream<PackResources> openResources(final PackLocationInfo ignored, final Pack.Metadata metadata) {
				return Stream.of(EaglerEPKPackResources.this);
			}
		};
	}

	@Override
	public ResourceManager asResourceManager() {
		FallbackResourceManager resourceManager = new FallbackResourceManager(PackType.CLIENT_RESOURCES, "minecraft");
		resourceManager.push(this);
		return resourceManager;
	}
}
