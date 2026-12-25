package com.prince.codereview.review;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewEvaluationCorpusTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void documentsExpectedDefectsAndKeepsTuningAndHeldOutCasesSeparate() throws IOException {
        List<FixtureLabel> fixtures;
        try (var manifest = getClass().getResourceAsStream("/review-evaluation/manifest.json")) {
            assertThat(manifest).isNotNull();
            fixtures = objectMapper.readValue(manifest, new TypeReference<>() {});
        }

        assertThat(fixtures).hasSize(13);
        assertThat(fixtures).filteredOn(fixture -> fixture.split().equals("tuning")).hasSize(3);
        assertThat(fixtures).filteredOn(fixture -> fixture.split().equals("held-out")).hasSize(3);
        assertThat(fixtures).filteredOn(FixtureLabel::liveEvaluation).hasSize(6);

        for (FixtureLabel fixture : fixtures) {
            String contents = readFixture(fixture.path());
            List<ExpectedDefect> expectedDefects = fixture.expectedDefects();
            if (expectedDefects.isEmpty()) {
                assertThat(fixture.cleanRationale()).as(fixture.id()).isNotBlank();
            }
            for (ExpectedDefect defect : expectedDefects) {
                List<Integer> acceptedLines = defect.acceptableAlternativeLine() > 0
                        ? List.of(defect.line(), defect.acceptableAlternativeLine()) : List.of(defect.line());
                for (int line : acceptedLines) {
                    assertThat(contents.lines().count())
                            .as("line %s in fixture %s", line, fixture.id())
                            .isGreaterThanOrEqualTo(line);
                    assertThat(contents.lines().skip(line - 1L).findFirst().orElse(""))
                            .as("labeled line %s in fixture %s", line, fixture.id())
                            .isNotBlank();
                }
                assertThat(defect.reason()).as(fixture.id()).isNotBlank();
                assertThat(defect.acceptableCorrection()).as(fixture.id()).isNotBlank();
                assertThat(defect.severity()).as(fixture.id()).isNotEmpty();
            }
        }

        FixtureLabel sameLine = fixtures.stream()
                .filter(fixture -> fixture.id().equals("same-line-two-defects"))
                .findFirst().orElseThrow();
        assertThat(sameLine.expectedDefects()).extracting(ExpectedDefect::line).containsOnly(3);
        assertThat(sameLine.expectedDefects()).extracting(ExpectedDefect::id)
                .containsExactlyInAnyOrder("sql-injection", "credential-disclosure");
    }

    private String readFixture(String path) throws IOException {
        try (var stream = getClass().getResourceAsStream("/review-evaluation/fixtures/" + path)) {
            assertThat(stream).as(path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record FixtureLabel(
            String id,
            String split,
            String path,
            boolean liveEvaluation,
            List<ExpectedDefect> expectedDefects,
            String cleanRationale) {
    }

    private record ExpectedDefect(
            String id,
            int line,
            int acceptableAlternativeLine,
            List<String> severity,
            String category,
            String reason,
            String acceptableCorrection,
            boolean ambiguous) {
    }
}
