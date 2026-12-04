package com.untamed.clanwar;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class Clan {

    private final String id;
    private String displayName;
    private String color = "white";
    private UUID leader;
    private final Map<UUID, String> members = new LinkedHashMap<>();
    private Point spawn;
    private Point core;

    private final Map<UUID, MemberRuntime> runtime = new HashMap<>();
    private double coreHealth;
    private double coreMaxHealth;
    private boolean coreAlive;
    private UUID king;
    private boolean eliminated;
    private int kills;

    Clan(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    String id() {
        return id;
    }

    String displayName() {
        return displayName;
    }

    void displayName(String value) {
        this.displayName = value;
    }

    String color() {
        return color;
    }

    void color(String value) {
        this.color = value;
    }

    UUID leader() {
        return leader;
    }

    void leader(UUID value) {
        this.leader = value;
    }

    Map<UUID, String> members() {
        return members;
    }

    String memberName(UUID uuid) {
        String name = members.get(uuid);
        return name != null ? name : "unknown";
    }

    Point spawn() {
        return spawn;
    }

    void spawn(Point value) {
        this.spawn = value;
    }

    Point core() {
        return core;
    }

    void core(Point value) {
        this.core = value;
    }

    void resetRuntime(double maxHealth) {
        runtime.clear();
        for (UUID uuid : members.keySet()) {
            runtime.put(uuid, new MemberRuntime());
        }
        coreMaxHealth = maxHealth;
        coreHealth = maxHealth;
        coreAlive = true;
        king = null;
        eliminated = false;
        kills = 0;
    }

    MemberRuntime runtime(UUID uuid) {
        return runtime.get(uuid);
    }

    Map<UUID, MemberRuntime> runtimeMap() {
        return runtime;
    }

    double coreHealth() {
        return coreHealth;
    }

    void coreHealth(double value) {
        this.coreHealth = value;
    }

    double coreMaxHealth() {
        return coreMaxHealth;
    }

    boolean coreAlive() {
        return coreAlive;
    }

    void coreAlive(boolean value) {
        this.coreAlive = value;
    }

    UUID king() {
        return king;
    }

    void king(UUID value) {
        this.king = value;
    }

    boolean eliminated() {
        return eliminated;
    }

    void eliminated(boolean value) {
        this.eliminated = value;
    }

    int kills() {
        return kills;
    }

    void kills(int value) {
        this.kills = value;
    }

    int membersInGame() {
        int count = 0;
        for (MemberRuntime memberRuntime : runtime.values()) {
            if (memberRuntime.state != MemberState.ELIMINATED) {
                count++;
            }
        }
        return count;
    }
}
