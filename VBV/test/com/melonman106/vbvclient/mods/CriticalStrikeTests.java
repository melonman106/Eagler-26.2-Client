package com.melonman106.vbvclient.mods;

import static com.melonman106.vbvclient.mods.TestKit.check;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Imports {@code artifacts/critical_strike.zip} when the repository has it, so the shipped port cannot drift away
 * from what the importer accepts. Run by {@link ModsCoreSelfTest} with {@code -Dvbv.criticalstrike=<artifacts>}.
 */
final class CriticalStrikeTests {
    private CriticalStrikeTests() {}

    static void run(String artifacts) {
        Path zip = Paths.get(artifacts, "critical_strike.zip");
        check(Files.isRegularFile(zip), "the Critical Strike zip is built: " + zip);
        if (!Files.isRegularFile(zip)) return;
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(zip);
        } catch (IOException ex) {
            check(false, "Critical Strike zip is readable: " + ex.getMessage());
            return;
        }
        ModPackage pkg = ModPackage.read(bytes);
        check(pkg.ok(), "Critical Strike imports: " + pkg.problems);
        check(pkg.warnings.isEmpty(), "Critical Strike imports without warnings: " + pkg.warnings);
        if (!pkg.ok()) return;

        check(pkg.manifest.id.equals("critical_strike") && pkg.manifest.version.equals("1.0.6"), "Critical Strike id and version");
        check(pkg.manifest.format == ModManifest.Format.FABRIC, "it uses the faked Fabric manifest format");
        check(pkg.manifest.multiplayer, "it is allowed on servers, so the server sees it in the mods list");
        check(pkg.manifest.dependencies.stream().anyMatch(dep -> dep.id().equals("fabric-api")), "it depends on the faked Fabric API");
        check(pkg.kinds.equals(List.of("event")), "it is an event-only mod: " + pkg.kinds);
        check(pkg.events.size() == 5, "four melee rules and one projectile rule: " + pkg.events.size());

        long melee = pkg.events.stream().filter(binding -> binding.event() == ModEvents.Event.ITEM_HIT_ENTITY).count();
        long ranged = pkg.events.stream().filter(binding -> binding.event() == ModEvents.Event.PROJECTILE_HIT).count();
        check(melee == 4 && ranged == 1, "event split: " + melee + " melee, " + ranged + " ranged");
        for (ModEvents.Binding binding : pkg.events) {
            check(binding.condition().chance() == 0.05, "5% base chance on " + binding.event().id);
            int damage = 0;
            for (ModEvents.Action action : binding.actions()) {
                if (action.kind() == ModEvents.Kind.DAMAGE) {
                    damage++;
                    check(action.volume() == 0.5F && action.flag(), "the crit adds half of the hit's damage");
                }
                if (action.kind() == ModEvents.Kind.PARTICLE || action.kind() == ModEvents.Kind.SOUND) {
                    check("other".equals(action.to()), "the crit effect is placed on the hit target");
                }
            }
            check(damage == 1, "exactly one damage action on " + binding.event().id);
        }

        check(pkg.icon != null && pkg.icon.length > 0, "the pack icon is read");
        check(pkg.files.containsKey("fabric.mod.json") && pkg.files.containsKey("events.json") && pkg.files.containsKey("pack.png"),
            "the zip keeps the manifest, rules and icon");
    }
}
