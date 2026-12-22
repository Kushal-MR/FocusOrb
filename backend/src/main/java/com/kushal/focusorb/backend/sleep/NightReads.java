package com.kushal.focusorb.backend.sleep;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class NightReads {
    private static final Duration INITIAL_MARGIN = Duration.ofDays(2);

    record Entry(String date, Night night, List<Nap> naps) {}
    record Night(String start, String end, int startOffsetS, int endOffsetS, long asleepMinutes,
                 long inBedMinutes, int sessionCount, HeartRate hr) {}
    record Nap(String start, String end, long minutes) {}
    record HeartRate(Double min, Double avg, long samples) {}
    private record Sample(Instant time, double bpm) {}

    private final JdbcClient jdbc;

    NightReads(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // An upload can rewrite sleep and pulse together. Read both from the same snapshot.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Entry> read(int days, LocalDate to) {
        List<NightRule.Block> blocks;
        if (to == null) {
            var latestEnd = jdbc.sql("""
                    SELECT end_time FROM hc_sleep_session
                    WHERE deleted_at IS NULL AND end_time - start_time <= make_interval(hours => :maxHours)
                    ORDER BY end_time DESC LIMIT 1
                    """).param("maxHours", (int) NightRule.MAX_SESSION.toHours()).query(OffsetDateTime.class).optional();
            if (latestEnd.isEmpty()) return List.of();

            // UTC gives SQL bounds only. The latest block's local date can be a day
            // earlier or later, and a different block can end on a later local date.
            LocalDate anchor = latestEnd.get().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
            blocks = completeBlocks(anchor.minusDays(days), anchor.plusDays(1));
        } else {
            blocks = completeBlocks(to.minusDays(days - 1L), to);
        }

        var byDate = NightRule.days(blocks);
        if (to == null) to = byDate.lastKey();
        LocalDate from = to.minusDays(days - 1L);
        var nights = byDate.subMap(from, true, to, true).values().stream()
                .map(NightRule.Day::night).filter(Objects::nonNull).toList();
        var samples = loadSamples(nights);

        var entries = new ArrayList<Entry>(days);
        for (int i = 0; i < days; i++) {
            LocalDate date = from.plusDays(i);
            var day = byDate.get(date);
            if (day == null) {
                entries.add(new Entry(date.toString(), null, List.of()));
            } else {
                var naps = day.naps().stream().map(block -> new Nap(block.start().toString(),
                        block.end().toString(), block.asleepMinutes())).toList();
                entries.add(new Entry(date.toString(), toNight(day.night(), samples), naps));
            }
        }
        return entries;
    }

    private List<NightRule.Block> completeBlocks(LocalDate from, LocalDate to) {
        Instant firstMidnight = utcMidnight(from);
        Instant afterLastDate = utcMidnight(to.plusDays(1));
        Instant earliestDateEnd = firstMidnight.minusSeconds(ZoneOffset.MAX.getTotalSeconds());
        Instant latestDateEnd = afterLastDate.plusSeconds(ZoneOffset.MAX.getTotalSeconds());
        Instant lower = firstMidnight.minus(INITIAL_MARGIN);
        Instant upper = afterLastDate.plus(INITIAL_MARGIN);
        Duration margin = INITIAL_MARGIN;
        while (true) {
            // An overlapping session can start outside the window. Fetch the entire row.
            var sessions = jdbc.sql("""
                    SELECT hc_id, start_time, end_time, start_zone_offset_s, end_zone_offset_s
                    FROM hc_sleep_session
                    WHERE deleted_at IS NULL AND end_time > :lower AND start_time < :upper
                    """).param("lower", lower.atOffset(ZoneOffset.UTC)).param("upper", upper.atOffset(ZoneOffset.UTC))
                    .query((rs, row) -> new NightRule.Session(rs.getString("hc_id"),
                            rs.getObject("start_time", OffsetDateTime.class).toInstant(),
                            rs.getObject("end_time", OffsetDateTime.class).toInstant(),
                            rs.getObject("start_zone_offset_s", Integer.class),
                            rs.getObject("end_zone_offset_s", Integer.class))).list();
            var blocks = NightRule.blocks(sessions);
            if (blocks.isEmpty()) return blocks;

            // A chain of short gaps can be arbitrarily long. Widen only the sides
            // where a session outside the window could still join a loaded block.
            var first = blocks.getFirst();
            var last = blocks.getLast();
            Instant left = first.start();
            Instant right = last.end();
            // An earlier omitted session cannot change the end of a block that already
            // ends before the requested dates. The same offset bound filters later blocks.
            boolean widenLeft = left.isBefore(lower.plus(NightRule.SPLIT_GAP))
                    && !first.end().isBefore(earliestDateEnd);
            boolean widenRight = right.isAfter(upper.minus(NightRule.SPLIT_GAP))
                    && last.start().isBefore(latestDateEnd);
            if (!widenLeft && !widenRight) return blocks;
            if (widenLeft) lower = left.minus(margin);
            if (widenRight) upper = right.plus(margin);
            margin = margin.multipliedBy(2);
        }
    }

    private List<Sample> loadSamples(List<NightRule.Block> nights) {
        if (nights.isEmpty()) return List.of();
        Instant start = nights.stream().map(NightRule.Block::start).min(Comparator.naturalOrder()).orElseThrow();
        Instant end = nights.stream().map(NightRule.Block::end).max(Comparator.naturalOrder()).orElseThrow();
        // Two records can hold a reading for the same instant. Average them into one, as the
        // phone does, so both show the same numbers for a night.
        return jdbc.sql("""
                SELECT sample_time, avg(bpm)::float8 AS bpm FROM live_heart_rate_sample
                WHERE sample_time >= :start AND sample_time < :end
                GROUP BY sample_time ORDER BY sample_time
                """).param("start", start.atOffset(ZoneOffset.UTC)).param("end", end.atOffset(ZoneOffset.UTC))
                .query((rs, row) -> new Sample(rs.getObject("sample_time", OffsetDateTime.class).toInstant(),
                        rs.getDouble("bpm"))).list();
    }

    private static Night toNight(NightRule.Block block, List<Sample> samples) {
        if (block == null) return null;
        double min = Double.MAX_VALUE;
        double sum = 0;
        long count = 0;
        // Use the union of the actual sleep intervals. A sample in overlapping sessions
        // counts once, and a sample during a gap is outside both. Intervals are [start, end).
        for (var interval : block.intervals()) {
            int index = firstSampleAtOrAfter(samples, interval.start());
            while (index < samples.size() && samples.get(index).time().isBefore(interval.end())) {
                double bpm = samples.get(index++).bpm();
                min = Math.min(min, bpm);
                sum += bpm;
                count++;
            }
        }
        var hr = count == 0 ? new HeartRate(null, null, 0) : new HeartRate(min, sum / count, count);
        return new Night(block.start().toString(), block.end().toString(), block.startOffsetS(), block.endOffsetS(),
                block.asleepMinutes(), block.span().toMinutes(), block.sessionCount(), hr);
    }

    private static int firstSampleAtOrAfter(List<Sample> samples, Instant time) {
        int low = 0;
        int high = samples.size();
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (samples.get(middle).time().isBefore(time)) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    private static Instant utcMidnight(LocalDate date) {
        return date.atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
