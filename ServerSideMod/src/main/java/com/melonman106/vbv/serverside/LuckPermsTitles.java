package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.PrefixNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes the player's dungeon title into LuckPerms as a chat prefix. This class is only loaded when LuckPerms is
 * installed on the server; without it the dungeon still works and no title is written.
 */
final class LuckPermsTitles {
    private static final Logger LOGGER = LoggerFactory.getLogger("VBVDungeon");

    private LuckPermsTitles() {}

    /** Sets the player's dungeon prefix to {@code title}, or removes the old dungeon prefix when {@code title} is null. */
    static void update(UUID playerId, DungeonTitles.TitleSpec title) {
        try {
            LuckPerms luckPerms = LuckPermsProvider.get();
            luckPerms.getUserManager().modifyUser(playerId, user -> apply(user, title))
                .exceptionally(error -> {
                    LOGGER.warn("Could not save the dungeon title for {}: {}", playerId, error.getMessage());
                    return null;
                });
        } catch (Throwable error) {
            LOGGER.warn("Could not set the dungeon title for {}: {}", playerId, error.toString());
        }
    }

    private static void apply(User user, DungeonTitles.TitleSpec title) {
        List<Node> old = new ArrayList<>();
        for (Node node : user.data().toCollection()) {
            Optional<PrefixNode> prefix = NodeType.PREFIX.tryCast(node);
            if (prefix.isPresent() && DungeonTitles.isDungeonPrefix(prefix.get().getMetaValue())) old.add(node);
        }
        for (Node node : old) user.data().remove(node);
        if (title != null) {
            user.data().add(PrefixNode.builder(title.prefix(), DungeonTitles.PREFIX_PRIORITY).build());
        }
    }
}
