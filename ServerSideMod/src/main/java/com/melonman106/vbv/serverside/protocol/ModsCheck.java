package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Compares what a server requires with what a client reported, using the same id and version rules the client's own
 * missing-mod screen uses.
 *
 * <p>Ids are exact: a requirement for {@code critical_strike} is met by an entry with that id and no other. Entries
 * the client marked {@code emulated} still count, because that is what such a client really reports.</p>
 */
public final class ModsCheck {
    /** One requirement that is not met, and why. */
    public record Missing(Requirement requirement, String detail) {
        public String label() {
            return requirement.name() + " (" + requirement.id() + ") " + detail;
        }
    }

    private ModsCheck() {}

    /** @param list what the client sent, or {@code null} when it sent nothing */
    public static List<Missing> check(List<Requirement> required, ModsList.Result list) {
        List<Missing> missing = new ArrayList<>();
        Map<String, String> have = list == null ? Map.of() : list.versions();
        for (Requirement requirement : required) {
            String version = have.get(requirement.id());
            if (version == null) {
                missing.add(new Missing(requirement, list == null
                    ? ": no mods list was received."
                    : ": not installed."));
                continue;
            }
            if (!ModVersion.Range.parse(requirement.version()).matches(ModVersion.parse(version))) {
                missing.add(new Missing(requirement, ": needs " + requirement.version() + " but has " + version + "."));
            }
        }
        return List.copyOf(missing);
    }

    public static boolean satisfied(List<Requirement> required, ModsList.Result list) {
        return check(required, list).isEmpty();
    }

    /** One line naming every missing mod, for the log and the kick text. */
    public static String summary(List<Missing> missing) {
        List<String> parts = new ArrayList<>();
        for (Missing entry : missing) parts.add(entry.label());
        return String.join(", ", parts);
    }
}
