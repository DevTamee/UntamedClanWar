package com.untamed.clanwar;

import java.util.UUID;

final class MemberRuntime {
    MemberState state = MemberState.ALIVE;
    long respawnAtMillis;
    long graceDeadlineMillis;
    long downUntilMillis;
    int reviveSeconds;
    UUID lastAttacker;
    boolean prepared;
    int kills;
    int deaths;
    Point deathPoint;
}
