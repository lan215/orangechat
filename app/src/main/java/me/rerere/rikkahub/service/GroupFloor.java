package me.rerere.rikkahub.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** A single user turn or continuation owns this floor. Only member indexes enter it; no prompts or tools. */
final class GroupFloor {
    private final List<Integer> order = new ArrayList<>();
    private final int limit, attemptLimit;
    private final boolean silentFirst, retry;
    private int cursor, firstPass, attempts, spoken, quiet, last = -1, pending = -1;
    private boolean stopped, optional, accepted;

    // Parse only the user's current prose. Ignore quoted lines, fenced code, mail and partial names.
    static List<Integer> mentions(String input, List<String> labels) {
        List<Integer> result = new ArrayList<>();
        boolean fenced = false;
        for (String raw : input.split("\n")) {
            String line = raw.trim();
            if (line.startsWith(">")) continue;
            if (line.startsWith("```") || line.startsWith("~~~")) { fenced = !fenced; continue; }
            if (fenced) continue;
            boolean code = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '`') { code = !code; continue; }
                if (code || (c != '@' && c != '＠')) continue;
                if (i > 0 && !separator(line.charAt(i - 1))) continue;
                int found = -1, length = 0;
                for (int k = 0; k < labels.size(); k++) {
                    String label = labels.get(k);
                    int end = i + 1 + label.length();
                    if (label.isEmpty() || label.length() < length || end > line.length()) continue;
                    if (!line.regionMatches(true, i + 1, label, 0, label.length())) continue;
                    if (end < line.length() && !separator(line.charAt(end))) continue;
                    if (end + 1 < line.length() && line.charAt(end) == '.' &&
                        Character.isLetterOrDigit(line.charAt(end + 1))) continue;
                    found = label.length() == length ? -1 : k;
                    length = label.length();
                }
                if (found >= 0 && !result.contains(found)) result.add(found);
                i += length;
            }
        }
        return result;
    }

    static boolean separator(char c) {
        return Character.isWhitespace(c) || "，。！？、；：,.!?:;()（）[]【】“”‘’".indexOf(c) >= 0;
    }

    static int directAddress(String input, List<String> labels) {
        for (String raw : input.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith(">")) continue;
            for (int i = 0; i < labels.size(); i++) {
                String label = labels.get(i);
                if (!label.isEmpty() && line.regionMatches(true, 0, label, 0, label.length()) &&
                    (line.length() == label.length() || separator(line.charAt(label.length())))) return i;
            }
            break;
        }
        return -1;
    }

    static int parseChoice(String text, int size) {
        if (text == null || !text.trim().matches("[1-9][0-9]{0,4}")) return -1;
        int index = Integer.parseInt(text.trim()) - 1;
        return index < size ? index : -1;
    }

    GroupFloor(int size, String mode, int previousFirst, int preferred, int retryIndex,
               boolean free, boolean silentFirst, int maximum, Random random) {
        if (size < 2) throw new IllegalArgumentException("At least two members required");
        this.retry = retryIndex >= 0;
        this.silentFirst = silentFirst && !retry;
        if (retry) {
            if (retryIndex >= size) throw new IllegalArgumentException("Member not found");
            order.add(retryIndex);
        } else {
            for (int i = 0; i < size; i++) order.add(i);
            if ("random".equals(mode)) Collections.shuffle(order, random);
            if ("rotate".equals(mode) && previousFirst >= 0 && previousFirst < size)
                Collections.rotate(order, -(previousFirst + 1));
            if (preferred >= 0 && preferred < size) {
                order.remove(Integer.valueOf(preferred));
                order.add(0, preferred);
            }
        }
        limit = retry ? 1 : free ? Math.max(size, Math.min(20, maximum)) : size;
        attemptLimit = !free || retry ? order.size() : limit + order.size();
    }

    private boolean continuation;

    // Shuffle/rotate once, then avoid opening with the previous speaker. No old mention or planner.
    static GroupFloor continuation(int size, String mode, int lastSpeaker, boolean free, int maximum, Random rng) {
        GroupFloor floor = new GroupFloor(size, mode, lastSpeaker, -1, -1, free, true, maximum, rng);
        if (floor.order.get(0) == lastSpeaker) Collections.rotate(floor.order, -1);
        floor.continuation = true;
        return floor;
    }

    // An explicit @ list is one pass in mention order; no planning, silence or extra speakers.
    GroupFloor(int size, List<Integer> targets) {
        if (size < 2 || targets.isEmpty()) throw new IllegalArgumentException("Missing targets");
        for (int index : targets) {
            if (index < 0 || index >= size) throw new IllegalArgumentException("Unknown target");
            if (!order.contains(index)) order.add(index);
        }
        retry = false;
        silentFirst = false;
        limit = order.size();
        attemptLimit = limit;
    }

    int next(boolean queued) {
        if (pending >= 0) throw new IllegalStateException("Unfinished turn");
        if (stopped || (continuation && queued) || spoken >= limit || attempts >= attemptLimit) return -1;
        optional = firstPass >= order.size();
        if (optional && (queued || spoken == 0 || quiet >= order.size() - 1)) return -1;
        for (int n = 0; n < order.size(); n++) {
            int candidate = order.get(cursor++ % order.size());
            if (optional && candidate == last) continue;
            firstPass++;
            attempts++;
            pending = candidate;
            return candidate;
        }
        return -1;
    }

    boolean isFollowUp() { return optional; }
    boolean maySkip() { return silentFirst || optional; }
    boolean completedNormally() { return accepted; }
    int count() { return spoken; }
    int attempts() { return attempts; }

    void finish(boolean visible, boolean skipped) {
        if (pending < 0) throw new IllegalStateException("No turn");
        if (visible) {
            last = pending;
            spoken++;
            quiet = 0;
            accepted = true;
        } else if (skipped && maySkip()) {
            quiet++;
            accepted = true;
        } else {
            // No automatic repeat after an error. Other first-pass speakers keep their opportunity.
            quiet++;
            if (optional || retry) stopped = true;
            else failed = true;
        }
        pending = -1;
        if (failed && firstPass >= order.size()) stopped = true;
    }
    private boolean failed;
}
