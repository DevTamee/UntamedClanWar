package com.untamed.clanwar;

import java.util.UUID;

record CutsceneContext(Clan clan, Point location, UUID player) {
    static final CutsceneContext NONE = new CutsceneContext(null, null, null);
}
