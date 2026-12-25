package net.lax1dude.eaglercraft.v1_8.teavmcompat.plugin;

import org.teavm.classlib.ResourceSupplier;
import org.teavm.classlib.ResourceSupplierContext;

/**
 * Embeds the classpath resources vanilla and ViaVersion read at runtime into the
 * generated wasm (TeaVM bundles no resources by default): en_us.json is what
 * the vanilla client jar itself ships, and Via's mapping data (assets/viaversion)
 * is what ViaVersion's mapping loader reads with ClassLoader.getResourceAsStream.
 * Runs inside the TeaVM build daemon, never ships.
 */
public class EaglerResourceSupplier implements ResourceSupplier {

	@Override
	public String[] supplyResources(ResourceSupplierContext context) {
		return new String[] {
			"version.json",
			"assets/minecraft/lang/en_us.json",
			"assets/viaversion/config.yml",
			"assets/viaversion/data/block-sound-set-registry-26.4.nbt",
			"assets/viaversion/data/block-transformer-registry-26.3.nbt",
			"assets/viaversion/data/blockConnections.nbt",
			"assets/viaversion/data/blockIds1.12to1.13.json",
			"assets/viaversion/data/blockNumberToString1.12.json",
			"assets/viaversion/data/blockstates-1.13.nbt",
			"assets/viaversion/data/channelmappings-1.13.json",
			"assets/viaversion/data/chat-registry-1.19.1.nbt",
			"assets/viaversion/data/chat-registry-1.19.nbt",
			"assets/viaversion/data/chat-types-1.19.nbt",
			"assets/viaversion/data/damage-types-1.19.4.nbt",
			"assets/viaversion/data/damage-types-1.20.3.nbt",
			"assets/viaversion/data/dimension-registry-1.16.2.nbt",
			"assets/viaversion/data/dispense-behavior-registry-26.4.nbt",
			"assets/viaversion/data/enchantments-1.21.nbt",
			"assets/viaversion/data/fluids-26.1.nbt",
			"assets/viaversion/data/heightmap-1.14.nbt",
			"assets/viaversion/data/identifier-table.nbt",
			"assets/viaversion/data/identifiers-1.10.nbt",
			"assets/viaversion/data/identifiers-1.11.nbt",
			"assets/viaversion/data/identifiers-1.12.nbt",
			"assets/viaversion/data/identifiers-1.13.2.nbt",
			"assets/viaversion/data/identifiers-1.13.nbt",
			"assets/viaversion/data/identifiers-1.14.nbt",
			"assets/viaversion/data/identifiers-1.15.nbt",
			"assets/viaversion/data/identifiers-1.16.2.nbt",
			"assets/viaversion/data/identifiers-1.16.nbt",
			"assets/viaversion/data/identifiers-1.17.nbt",
			"assets/viaversion/data/identifiers-1.18.nbt",
			"assets/viaversion/data/identifiers-1.19.3.nbt",
			"assets/viaversion/data/identifiers-1.19.4.nbt",
			"assets/viaversion/data/identifiers-1.19.nbt",
			"assets/viaversion/data/identifiers-1.20.2.nbt",
			"assets/viaversion/data/identifiers-1.20.3.nbt",
			"assets/viaversion/data/identifiers-1.20.5.nbt",
			"assets/viaversion/data/identifiers-1.20.nbt",
			"assets/viaversion/data/identifiers-1.21.11.nbt",
			"assets/viaversion/data/identifiers-1.21.2.nbt",
			"assets/viaversion/data/identifiers-1.21.4.nbt",
			"assets/viaversion/data/identifiers-1.21.5.nbt",
			"assets/viaversion/data/identifiers-1.21.6.nbt",
			"assets/viaversion/data/identifiers-1.21.7.nbt",
			"assets/viaversion/data/identifiers-1.21.9.nbt",
			"assets/viaversion/data/identifiers-1.21.nbt",
			"assets/viaversion/data/identifiers-1.8.nbt",
			"assets/viaversion/data/identifiers-1.9.4.nbt",
			"assets/viaversion/data/identifiers-1.9.nbt",
			"assets/viaversion/data/identifiers-26.1.nbt",
			"assets/viaversion/data/identifiers-26.2.nbt",
			"assets/viaversion/data/identifiers-26.3.nbt",
			"assets/viaversion/data/identifiers-26.4.nbt",
			"assets/viaversion/data/itemrecipes1_12_2to1_13.json",
			"assets/viaversion/data/jukebox-songs-1.21.nbt",
			"assets/viaversion/data/mapping-lang-1.12-1.13.txt",
			"assets/viaversion/data/mappings-1.12to1.13.nbt",
			"assets/viaversion/data/mappings-1.13.2to1.14.nbt",
			"assets/viaversion/data/mappings-1.13to1.13.2.nbt",
			"assets/viaversion/data/mappings-1.14to1.15.nbt",
			"assets/viaversion/data/mappings-1.15to1.16.nbt",
			"assets/viaversion/data/mappings-1.16.2to1.17.nbt",
			"assets/viaversion/data/mappings-1.16to1.16.2.nbt",
			"assets/viaversion/data/mappings-1.17to1.18.nbt",
			"assets/viaversion/data/mappings-1.18to1.19.nbt",
			"assets/viaversion/data/mappings-1.19.3to1.19.4.nbt",
			"assets/viaversion/data/mappings-1.19.4to1.20.nbt",
			"assets/viaversion/data/mappings-1.19to1.19.3.nbt",
			"assets/viaversion/data/mappings-1.20.2to1.20.3.nbt",
			"assets/viaversion/data/mappings-1.20.3to1.20.5.nbt",
			"assets/viaversion/data/mappings-1.20.5to1.21.nbt",
			"assets/viaversion/data/mappings-1.20to1.20.2.nbt",
			"assets/viaversion/data/mappings-1.21.11to26.1.nbt",
			"assets/viaversion/data/mappings-1.21.2to1.21.4.nbt",
			"assets/viaversion/data/mappings-1.21.4to1.21.5.nbt",
			"assets/viaversion/data/mappings-1.21.5to1.21.6.nbt",
			"assets/viaversion/data/mappings-1.21.6to1.21.7.nbt",
			"assets/viaversion/data/mappings-1.21.7to1.21.9.nbt",
			"assets/viaversion/data/mappings-1.21.9to1.21.11.nbt",
			"assets/viaversion/data/mappings-1.21to1.21.2.nbt",
			"assets/viaversion/data/mappings-26.1to26.2.nbt",
			"assets/viaversion/data/mappings-26.2to26.3.nbt",
			"assets/viaversion/data/mappings-26.3to26.4.nbt",
			"assets/viaversion/data/sound-variant-registries-26.1.nbt",
			"assets/viaversion/data/timeline-registry-1.21.11.nbt",
		};
	}

}
