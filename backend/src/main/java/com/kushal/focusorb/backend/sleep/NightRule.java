package com.kushal.focusorb.backend.sleep;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/** Groups live sleep sessions using their instants for duration and their offsets for dates. */
final class NightRule {
    static final Duration SPLIT_GAP = Duration.ofMinutes(90);
    private static final Duration MIN_NIGHT = Duration.ofHours(3);
    // Nobody sleeps this long. One broken session spanning months would otherwise swallow
    // every real night inside it. The archive keeps it; only the calculation skips it.
    static final Duration MAX_SESSION = Duration.ofHours(24);

    record Session(String id, Instant start, Instant end, Integer startOffset, Integer endOffset) {
        int startOffsetS() {
            return startOffset != null ? startOffset : endOffsetS();
        }

        int endOffsetS() {
            // Some Health Connect sessions omit an end offset. Use the start offset, then UTC.
            if (endOffset != null) return endOffset;
            return startOffset != null ? startOffset : 0;
        }
    }

    record Interval(Instant start, Instant end) {}

    record Block(Instant start, Instant end, int startOffsetS, int endOffsetS,
                 int sessionCount, List<Interval> intervals) {
        LocalDate date() {
            return end.atOffset(ZoneOffset.ofTotalSeconds(endOffsetS)).toLocalDate();
        }

        Duration span() {
            return Duration.between(start, end);
        }

        long asleepMinutes() {
            // Sum first, so rounding partial minutes happens only once per night.
            Duration asleep = Duration.ZERO;
            for (Interval interval : intervals) {
                asleep = asleep.plus(Duration.between(interval.start(), interval.end()));
            }
            return asleep.toMinutes();
        }
    }

    record Day(Block night, List<Block> naps) {}

    static List<Block> blocks(List<Session> sessions) {
        var sorted = sessions.stream()
                .filter(s -> Duration.between(s.start(), s.end()).compareTo(MAX_SESSION) <= 0)
                .sorted(Comparator.comparing(Session::start)
                .thenComparing(Session::end, Comparator.reverseOrder())
                .thenComparing(Session::id)).toList();
        var blocks = new ArrayList<Block>();
        int index = 0;
        while (index < sorted.size()) {
            Session first = sorted.get(index++);
            Session last = first;
            int count = 1;
            var intervals = new ArrayList<Interval>();
            intervals.add(new Interval(first.start(), first.end()));
            while (index < sorted.size()) {
                Session next = sorted.get(index);
                // Compare with the furthest end so a nested session cannot shorten a block.
                if (!next.start().isBefore(last.end().plus(SPLIT_GAP))) break;
                index++;
                count++;

                Interval tail = intervals.getLast();
                if (next.start().isAfter(tail.end())) {
                    intervals.add(new Interval(next.start(), next.end()));
                } else if (next.end().isAfter(tail.end())) {
                    intervals.set(intervals.size() - 1, new Interval(tail.start(), next.end()));
                }
                if (next.end().isAfter(last.end())) last = next;
            }
            blocks.add(new Block(first.start(), last.end(), first.startOffsetS(), last.endOffsetS(),
                    count, List.copyOf(intervals)));
        }
        return blocks;
    }

    static NavigableMap<LocalDate, Day> days(List<Block> blocks) {
        var byDate = new TreeMap<LocalDate, List<Block>>();
        for (Block block : blocks) {
            byDate.computeIfAbsent(block.date(), ignored -> new ArrayList<>()).add(block);
        }

        var days = new TreeMap<LocalDate, Day>();
        byDate.forEach((date, candidates) -> {
            Block night = null;
            for (Block block : candidates) {
                // Keep the earlier block when two spans are equal.
                if (block.span().compareTo(MIN_NIGHT) >= 0
                        && (night == null || block.span().compareTo(night.span()) > 0)) {
                    night = block;
                }
            }
            var naps = new ArrayList<>(candidates);
            naps.remove(night);
            days.put(date, new Day(night, List.copyOf(naps)));
        });
        return days;
    }
}
