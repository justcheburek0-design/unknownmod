package com.unknownmod.event;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EliminationRulesTest {
    private final UUID victim = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @Test void ordinaryKillDoesNotEliminate() {
        assertFalse(EliminationRules.eliminated(victim, other, false, false));
    }
    @Test void anyOpponentCanEliminateDuringReveal() {
        assertTrue(EliminationRules.eliminated(victim, other, true, false));
        assertTrue(EliminationRules.eliminated(victim, other, true, true));
    }
    @Test void correctNameWorksWithoutReveal() {
        assertTrue(EliminationRules.eliminated(victim, other, false, true));
        assertTrue(EliminationRules.matches(" [ALiCe] ", "Alice"));
    }
    @Test void wrongNamesDoNotCount() {
        assertFalse(EliminationRules.matches("JustPlayer", "Alice"));
        assertFalse(EliminationRules.matches("Alice!", "Alice"));
        assertFalse(EliminationRules.matches(null, ""));
    }
    @Test void selfAndEnvironmentAreNotOpponents() {
        assertFalse(EliminationRules.eliminated(victim, victim, true, true));
        assertFalse(EliminationRules.eliminated(victim, null, true, false));
    }
}
