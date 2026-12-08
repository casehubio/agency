package io.casehub.agency.speech.ws;

import io.casehub.agency.speech.ConversationTurn;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class BoundedHistory {
    private final ArrayDeque<ConversationTurn> turns;
    private final int capacity;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public BoundedHistory(int capacity) {
        this.capacity = capacity;
        this.turns = new ArrayDeque<>(capacity);
    }

    public void add(ConversationTurn turn) {
        lock.writeLock().lock();
        try {
            if (turns.size() >= capacity) {
                turns.pollFirst();
            }
            turns.addLast(turn);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public List<ConversationTurn> snapshot() {
        lock.readLock().lock();
        try {
            return List.copyOf(turns);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int size() {
        lock.readLock().lock();
        try {
            return turns.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public @Nullable String lastAssistantText() {
        lock.readLock().lock();
        try {
            var it = turns.descendingIterator();
            while (it.hasNext()) {
                var t = it.next();
                if ("assistant".equals(t.role())) return t.text();
            }
            return null;
        } finally {
            lock.readLock().unlock();
        }
    }
}
