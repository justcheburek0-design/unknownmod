package com.unknownmod.util;

import com.unknownmod.UnknownMod;
import net.minecraft.commands.CommandSourceStack;

/** Structured audit log for administrative changes. */
public final class AuditLogger {
    private AuditLogger() {
    }

    public static void log(CommandSourceStack source, String action, String details) {
        String actor = source == null ? "server" : source.getTextName();
        UnknownMod.LOGGER.info("AUDIT actor={} action={} details={}", actor, action, details == null ? "" : details);
    }
}
