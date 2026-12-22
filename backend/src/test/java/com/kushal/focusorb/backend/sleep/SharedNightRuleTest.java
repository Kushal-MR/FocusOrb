package com.kushal.focusorb.backend.sleep;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class SharedNightRuleTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void matchesPhoneFixtures() throws IOException {
        try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/night-rule-cases.json"))) {
            var cases = json.readTree(stream);
            assertThat(cases.isArray()).isTrue();
            assertThat(cases.size()).isPositive();
            for (JsonNode fixture : cases) {
                var sessions = new ArrayList<NightRule.Session>();
                for (JsonNode session : fixture.get("sessions")) {
                    sessions.add(new NightRule.Session(session.get("id").asString(),
                            Instant.parse(session.get("start").asString()),
                            Instant.parse(session.get("end").asString()),
                            offset(session.get("startOffsetSeconds")), offset(session.get("endOffsetSeconds"))));
                }

                ArrayNode actual = json.createArrayNode();
                NightRule.days(NightRule.blocks(sessions)).forEach((date, day) -> {
                    var row = actual.addObject();
                    row.put("date", date.toString());
                    if (day.night() == null) row.putNull("night");
                    else row.set("night", block(day.night()));
                    var naps = row.putArray("naps");
                    day.naps().forEach(nap -> naps.add(block(nap)));
                });

                // Parse the serialized numbers so Jackson uses the same numeric node types as the fixture.
                assertThat(json.readTree(json.writeValueAsBytes(actual)))
                        .as(fixture.get("name").asString()).isEqualTo(fixture.get("days"));
            }
        }
    }

    private static Integer offset(JsonNode node) {
        return node.isNull() ? null : node.asInt();
    }

    private ObjectNode block(NightRule.Block block) {
        var node = json.createObjectNode();
        node.put("start", block.start().toString());
        node.put("end", block.end().toString());
        node.put("startOffsetSeconds", block.startOffsetS());
        node.put("endOffsetSeconds", block.endOffsetS());
        node.put("asleepMinutes", block.asleepMinutes());
        node.put("inBedMinutes", block.span().toMinutes());
        node.put("sessionCount", block.sessionCount());
        var intervals = node.putArray("intervals");
        for (var interval : block.intervals()) {
            var entry = intervals.addObject();
            entry.put("start", interval.start().toString());
            entry.put("end", interval.end().toString());
        }
        return node;
    }
}
