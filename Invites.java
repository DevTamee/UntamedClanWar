package com.untamed.clanwar;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class Invites {

    record Invite(String clanId, String inviterName, long expiresAt) {
    }

    private final UntamedClanWar plugin;
    private final Map<UUID, Invite> pending = new HashMap<>();

    Invites(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    void add(UUID target, String clanId, String inviterName) {
        long expires = System.currentTimeMillis() + plugin.settings().inviteExpireSeconds * 1000L;
        pending.put(target, new Invite(clanId, inviterName, expires));
    }

    Invite take(UUID target) {
        Invite invite = pending.remove(target);
        if (invite == null || invite.expiresAt() < System.currentTimeMillis()) {
            return null;
        }
        return invite;
    }

    void forget(UUID target) {
        pending.remove(target);
    }

    void clear() {
        pending.clear();
    }
}
