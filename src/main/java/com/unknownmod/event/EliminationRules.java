package com.unknownmod.event;

import java.util.UUID;

final class EliminationRules {
    static boolean eliminated(UUID victim, UUID attacker, boolean exposed, boolean named) {
        return attacker != null && !attacker.equals(victim) && (exposed || named);
    }

    static boolean matches(String weapon, String original) {
        String name = normalizeKillName(weapon);
        return !name.isEmpty() && name.equalsIgnoreCase(normalizeKillName(original));
    }

    private static String normalizeKillName(String value) {
        if (value == null) {
            return "";
        }

        String normalized = value.trim();
        if (normalized.length() >= 2) {
            char first = normalized.charAt(0);
            char last = normalized.charAt(normalized.length() - 1);
            if ((first == '[' && last == ']') || (first == '(' && last == ')') || (first == '{' && last == '}')) {
                normalized = normalized.substring(1, normalized.length() - 1).trim();
            }
        }

        return normalized;
    }

}
