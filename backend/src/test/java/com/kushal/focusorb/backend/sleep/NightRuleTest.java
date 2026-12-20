package com.kushal.focusorb.backend.sleep;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NightRuleTest {
    @Test
    void splitNightMergesButWakeTimeIsNotAsleep() {
        var first = session("first", "08T22:00:00", "09T01:00:00");
        var second = session("second", "09T01:38:00", "09T06:00:00");
        var night = NightRule.days(NightRule.blocks(List.of(second, first))).get(date(9)).night();

        assertThat(night.start()).isEqualTo(first.start());
        assertThat(night.end()).isEqualTo(second.end());
        assertThat(night.sessionCount()).isEqualTo(2);
        assertThat(night.asleepMinutes()).isEqualTo(442);
        assertThat(night.span().toMinutes()).isEqualTo(480);
    }

    @Test
    void aGapOfExactlyNinetyMinutesSplitsButJustUnderMerges() {
        var first = session("first", "09T01:00:00", "09T05:00:00");
        var justUnder = session("under", "09T06:29:59.999999", "09T07:00:00");
        var exact = session("exact", "09T06:30:00", "09T07:00:00");

        assertThat(NightRule.blocks(List.of(first, justUnder))).hasSize(1);
        assertThat(NightRule.blocks(List.of(first, exact))).hasSize(2);
    }

    @Test
    void crossingMidnightBelongsToTheWakeDateAndAfternoonNapStaysSeparate() {
        var overnight = session("overnight", "08T23:00:00", "09T06:00:00");
        var nap = session("nap", "09T14:00:00", "09T14:30:00");
        var days = NightRule.days(NightRule.blocks(List.of(nap, overnight)));

        assertThat(days).containsOnlyKeys(date(9));
        assertThat(days.get(date(9)).night().start()).isEqualTo(overnight.start());
        assertThat(days.get(date(9)).naps()).singleElement().satisfies(block -> {
            assertThat(block.start()).isEqualTo(nap.start());
            assertThat(block.asleepMinutes()).isEqualTo(30);
        });
    }

    @Test
    void wakeDateUsesTheEndingSessionsOwnOffset() {
        var first = session("first", "08T15:00:00", "08T18:00:00");
        var last = new NightRule.Session("last", at("08T18:38:00"), at("08T20:00:00"), 0, 19_800);
        var days = NightRule.days(NightRule.blocks(List.of(first, last)));

        assertThat(days).containsOnlyKeys(date(9));
        assertThat(days.get(date(9)).night().startOffsetS()).isZero();
        assertThat(days.get(date(9)).night().endOffsetS()).isEqualTo(19_800);
    }

    @Test
    void missingEndOffsetFallsBackToStartThenUtc() {
        var withStart = new NightRule.Session("start", at("08T16:00:00"), at("08T20:00:00"), 19_800, null);
        var withoutOffsets = new NightRule.Session("utc", at("08T16:00:00"), at("08T20:00:00"), null, null);

        assertThat(NightRule.blocks(List.of(withStart)).getFirst().date()).isEqualTo(date(9));
        assertThat(NightRule.blocks(List.of(withoutOffsets)).getFirst().date()).isEqualTo(date(8));
    }

    @Test
    void overlappingAndNestedSessionsCountTheirUnionOnce() {
        var first = session("first", "08T22:00:00", "09T02:00:00");
        var nested = session("nested", "08T22:30:00", "08T23:00:00");
        var overlap = session("overlap", "09T01:00:00", "09T03:00:00");
        var block = NightRule.blocks(List.of(overlap, nested, first)).getFirst();

        assertThat(block.sessionCount()).isEqualTo(3);
        assertThat(block.asleepMinutes()).isEqualTo(300);
        assertThat(block.intervals()).containsExactly(new NightRule.Interval(first.start(), overlap.end()));
    }

    @Test
    void longestInBedBlockWinsEvenWhenAnotherBlockHasMoreSleep() {
        var early = session("early", "09T01:00:00", "09T04:00:00");
        var laterFirst = session("later-first", "09T11:00:00", "09T12:15:00");
        var laterLast = session("later-last", "09T13:30:00", "09T14:45:00");
        var day = NightRule.days(NightRule.blocks(List.of(early, laterFirst, laterLast))).get(date(9));

        assertThat(day.night().start()).isEqualTo(laterFirst.start());
        assertThat(day.night().asleepMinutes()).isEqualTo(150);
        assertThat(day.naps()).singleElement().satisfies(block -> assertThat(block.start()).isEqualTo(early.start()));
    }

    @Test
    void threeHoursQualifiesAndEqualSpansKeepTheEarlierBlock() {
        var first = session("first", "09T01:00:00", "09T04:00:00");
        var second = session("second", "09T10:00:00", "09T13:00:00");
        var day = NightRule.days(NightRule.blocks(List.of(second, first))).get(date(9));

        assertThat(day.night().start()).isEqualTo(first.start());
        assertThat(day.naps()).hasSize(1);
    }

    @Test
    void shortBlocksLeaveTheNightNull() {
        var first = session("first", "09T01:00:00", "09T03:59:59");
        var second = session("second", "09T13:00:00", "09T14:00:00");
        var day = NightRule.days(NightRule.blocks(List.of(second, first))).get(date(9));

        assertThat(day.night()).isNull();
        assertThat(day.naps()).extracting(NightRule.Block::asleepMinutes).containsExactly(179L, 60L);
    }

    private static NightRule.Session session(String id, String start, String end) {
        return new NightRule.Session(id, at(start), at(end), 0, 0);
    }

    private static Instant at(String dayAndTime) {
        return Instant.parse("2026-12-" + dayAndTime + "Z");
    }

    private static LocalDate date(int day) {
        return LocalDate.of(2026, 12, day);
    }
}
