package com.kushal.focusorb.backend.ingest;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.Valid;
import java.lang.annotation.*;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record Batch(@NotNull UUID batchId, @NotNull @Size(min = 1, max = 1000) List<@NotNull @Valid Item> items) {

    @Target({ElementType.FIELD, ElementType.TYPE_USE})
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = {})
    @Pattern(regexp = "[^\\x00]*")
    @ReportAsSingleViolation
    public @interface PgText {
        String message() default "must not contain U+0000";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = Sleep.class, name = "hc_sleep_upsert"),
        @JsonSubTypes.Type(value = HeartRate.class, name = "hc_heart_rate_upsert"),
        @JsonSubTypes.Type(value = Resting.class, name = "hc_resting_heart_rate_upsert"),
        @JsonSubTypes.Type(value = Delete.class, name = "hc_delete"),
        @JsonSubTypes.Type(value = Gap.class, name = "sync_gap"),
        @JsonSubTypes.Type(value = Focus.class, name = "focus_session"),
        @JsonSubTypes.Type(value = Tap.class, name = "tap")
    })
    sealed interface Item permits Sleep, HeartRate, Resting, Delete, Gap, Focus, Tap {}

    record Sleep(@NotBlank @PgText @Size(max = 512) String hcId, @NotNull Instant startTime, @NotNull Instant endTime,
                 @Min(-64800) @Max(64800) Integer startZoneOffsetS,
                 @Min(-64800) @Max(64800) Integer endZoneOffsetS,
                 JsonNode stages, @NotBlank @PgText String dataOrigin, @NotNull Instant hcLastModified) implements Item {

        @AssertTrue(message = "stages must not contain U+0000")
        public boolean isStagesValid() {
            return stages == null || validJsonText(stages);
        }

        private static boolean validJsonText(JsonNode node) {
            if (node.isString()) return node.asString().indexOf('\0') < 0;
            for (String key : node.propertyNames()) {
                if (key.indexOf('\0') >= 0) return false;
            }
            for (JsonNode child : node) {
                if (!validJsonText(child)) return false;
            }
            return true;
        }

        @AssertTrue(message = "endTime must be after startTime")
        public boolean isIntervalValid() {
            return startTime == null || endTime == null || endTime.isAfter(startTime);
        }
    }

    record HeartRate(@NotNull @Valid HeartRecord record, @NotNull List<@Valid @NotNull Sample> samples)
            implements Item {

        // The child table identifies a sample by its timestamp within the parent record.
        @AssertTrue(message = "samples must have distinct sampleTime values")
        public boolean isSampleTimesValid() {
            if (samples == null) return true;
            var times = new HashSet<Instant>();
            return samples.stream().allMatch(s -> s == null || s.sampleTime() == null || times.add(s.sampleTime()));
        }
    }

    record HeartRecord(@NotBlank @PgText @Size(max = 512) String hcId, @NotNull Instant startTime, @NotNull Instant endTime,
                       @Min(-64800) @Max(64800) Integer startZoneOffsetS,
                       @Min(-64800) @Max(64800) Integer endZoneOffsetS,
                       @NotBlank @PgText String dataOrigin, @NotNull Instant hcLastModified) {

        @AssertTrue(message = "endTime must be at or after startTime")
        public boolean isIntervalValid() {
            return startTime == null || endTime == null || !endTime.isBefore(startTime);
        }
    }

    record Sample(@NotNull Instant sampleTime, @NotNull @Min(1) @Max(300) Integer bpm) {}
    record Resting(@NotBlank @PgText @Size(max = 512) String hcId, @NotNull Instant time,
                   @Min(-64800) @Max(64800) Integer zoneOffsetS,
                   @NotNull @Min(1) @Max(300) Integer bpm, @NotBlank @PgText String dataOrigin,
                   @NotNull Instant hcLastModified) implements Item {}

    enum RecordType {
        sleep("hc_sleep_session"), heart_rate("hc_heart_rate_record"), resting_heart_rate("hc_resting_heart_rate");
        final String table;
        RecordType(String table) { this.table = table; }
    }

    record Delete(@NotNull RecordType recordType, @NotBlank @PgText @Size(max = 512) String hcId,
                  @NotNull Instant observedAt) implements Item {}
    record Gap(@NotNull RecordType recordType, @NotNull Instant windowStart, @NotNull Instant windowEnd) implements Item {
        @AssertTrue(message = "windowEnd must be at or after windowStart")
        public boolean isIntervalValid() {
            return windowStart == null || windowEnd == null || !windowEnd.isBefore(windowStart);
        }
    }

    enum Outcome { completed, shattered, cancelled, expired, unfinished }
    enum StartedBy { watch, phone, nfc }
    enum Action { water, focus_toggle }
    enum Source { phone, watch }

    record Focus(@NotNull UUID sessionId, @NotNull Instant startedAt, @NotNull Instant endedAt,
                 @NotNull @Min(-64800) @Max(64800) Integer zoneOffsetS, @NotNull @Positive Integer plannedMinutes,
                 @NotNull Outcome outcome, @PositiveOrZero Integer distractions,
                 Map<@PgText String, @NotNull @PositiveOrZero Integer> distractionsPerApp, @NotNull StartedBy startedBy)
            implements Item {
        public Focus {
            if (distractions == null) distractions = 0;
            if (distractionsPerApp == null) distractionsPerApp = Map.of();
        }

        @AssertTrue(message = "endedAt must be at or after startedAt")
        public boolean isIntervalValid() {
            return startedAt == null || endedAt == null || !endedAt.isBefore(startedAt);
        }
    }

    record Tap(@NotNull UUID eventId, @NotNull Action action, @NotBlank @PgText String tagId, @NotNull Instant tappedAt,
               @NotNull @Min(-64800) @Max(64800) Integer zoneOffsetS, @NotNull Source source) implements Item {}
}
