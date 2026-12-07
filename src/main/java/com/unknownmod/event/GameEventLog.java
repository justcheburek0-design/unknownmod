package com.unknownmod.event;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/** Bounded, server-thread event history; deliberately independent of Minecraft runtime. */
public final class GameEventLog {
    public record Entry(long timestamp, String type, String subject, String detail) {
        public Entry {
            Objects.requireNonNull(type, "type");
            subject = subject == null ? "" : subject;
            detail = detail == null ? "" : detail;
        }
    }

    private final int capacity;
    private final Deque<Entry> entries = new ArrayDeque<>();

    public GameEventLog(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
    }

    public void append(long timestamp, String type, String subject, String detail) {
        if (entries.size() == capacity) entries.removeFirst();
        entries.addLast(new Entry(timestamp, type, subject, detail));
    }

    public List<Entry> snapshot() {
        return List.copyOf(new ArrayList<>(entries));
    }

    public void clear() {
        entries.clear();
    }
}
