package com.prince.codereview.review;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReviewEngineServiceTest {

    private final ReviewEngineService service = new ReviewEngineService();

    @Test
    void mergesDuplicateStaticAndAiFindingsAndResolvesConflictingLabelsConservatively() {
        ReviewFinding staticFinding = finding(
                "src\\Main.java", 7, ReviewFinding.Severity.MEDIUM,
                ReviewFinding.Category.MAINTAINABILITY, " Input validation ",
                " Caller input   reaches a query. ", ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding aiFinding = finding(
                "src/Main.java", 7, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "input validation",
                "caller input reaches a query.", ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(staticFinding), List.of(aiFinding)));

        assertThat(result.findings()).singleElement().satisfies(merged -> {
            assertThat(merged.filePath()).isEqualTo("src/Main.java");
            assertThat(merged.lineNumber()).isEqualTo(7);
            assertThat(merged.severity()).isEqualTo(ReviewFinding.Severity.HIGH);
            assertThat(merged.category()).isEqualTo(ReviewFinding.Category.SECURITY);
            assertThat(merged.source()).isEqualTo(ReviewFinding.Source.BOTH);
            assertThat(merged.title()).isEqualTo("Input validation");
            assertThat(merged.description()).isEqualTo("Caller input reaches a query.");
        });
        assertThat(result.qualityScore()).isEqualTo(85);
        assertThat(result.securityScore()).isEqualTo(85);
        assertThat(result.maintainabilityScore()).isEqualTo(100);
        assertThat(result.overallScore()).isEqualTo(90);
        assertThat(result.summaryText())
                .contains("Merged 1 duplicate report(s)")
                .contains("Resolved 1 conflicting severity/category label(s)");
    }

    @Test
    void keepsDifferentlyWordedSqlFindingsSeparateAtTheSameLocation() {
        ReviewFinding semgrep = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.MEDIUM,
                ReviewFinding.Category.SECURITY, "java.lang.security.audit.formatted-sql-string.formatted-sql-string",
                "A formatted string in a SQL statement could lead to SQL injection.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding groq = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "SQL injection risk",
                "The email parameter is concatenated into the SQL query and can be injected.",
                ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(semgrep), List.of(groq)));

        assertThat(result.findings()).hasSize(2);
        assertThat(result.findings()).extracting(ReviewFinding::source)
                .containsExactlyInAnyOrder(ReviewFinding.Source.STATIC_ANALYSIS, ReviewFinding.Source.AI);
    }

    @Test
    void keepsDifferentlyWordedSqlFindingsSeparateAcrossAdjacentLines() {
        ReviewFinding semgrep = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "java.lang.security.audit.formatted-sql-string.formatted-sql-string",
                "A formatted string in a SQL statement could lead to SQL injection.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding groq = finding("src/SqlLookup.java", 10, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "SQL injection vulnerability",
                "The email parameter is concatenated into the SQL query.", ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(semgrep), List.of(groq)));

        assertThat(result.findings()).hasSize(2);
        assertThat(result.findings()).extracting(ReviewFinding::lineNumber)
                .containsExactlyInAnyOrder(9, 10);
        assertThat(result.findings()).noneMatch(finding -> finding.source() == ReviewFinding.Source.BOTH);
    }

    @Test
    void preservesAmbiguousSameFamilyReportsWhenMultipleStaticCandidatesExist() {
        ReviewFinding firstStatic = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "formatted-sql-string",
                "A formatted SQL statement could lead to SQL injection.", ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding secondStatic = finding("src/SqlLookup.java", 10, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "formatted-sql-string",
                "A different formatted SQL statement could lead to SQL injection.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding ai = finding("src/SqlLookup.java", 10, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "SQL injection vulnerability",
                "The email parameter is concatenated into the SQL query.", ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(firstStatic, secondStatic), List.of(ai)));

        assertThat(result.findings()).hasSize(3);
        assertThat(result.findings()).noneMatch(finding -> finding.source() == ReviewFinding.Source.BOTH);
    }

    @Test
    void preservesDifferentlyWordedLiveSqlReportsWithoutDroppingSeparateFindings() {
        ReviewFinding semgrepSql = finding("SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "java.lang.security.audit.formatted-sql-string.formatted-sql-string",
                "A formatted string in a SQL statement could lead to SQL injection.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        List<ReviewFinding> groqFindings = List.of(
                finding("SqlLookup.java", 10, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "SQL injection vulnerability",
                        "The email parameter is concatenated into the SQL query.", ReviewFinding.Source.AI),
                finding("SqlLookup.java", 10, ReviewFinding.Severity.MEDIUM,
                        ReviewFinding.Category.CODE_QUALITY, "ResultSet not closed",
                        "The ResultSet is not explicitly closed.", ReviewFinding.Source.AI),
                finding("FileReader.java", 8, ReviewFinding.Severity.MEDIUM,
                        ReviewFinding.Category.CODE_QUALITY, "InputStream not closed",
                        "Use try-with-resources to close the stream.", ReviewFinding.Source.AI),
                finding("PageWindow.java", 7, ReviewFinding.Severity.HIGH,
                        ReviewFinding.Category.CODE_QUALITY, "Off-by-one access",
                        "The loop accesses the array length index.", ReviewFinding.Source.AI),
                finding("ReportService.java", 9, ReviewFinding.Severity.HIGH,
                        ReviewFinding.Category.SECURITY, "Missing authorization check",
                        "The current user is not checked before loading the report.", ReviewFinding.Source.AI));

        ReviewEngineResult result = service.evaluate(pipeline(List.of(semgrepSql), groqFindings));

        assertThat(result.findings()).hasSize(6);
        assertThat(result.findings()).filteredOn(finding -> finding.filePath().equals("SqlLookup.java"))
                .hasSize(3);
        assertThat(result.findings()).anySatisfy(finding -> {
            assertThat(finding.filePath()).isEqualTo("SqlLookup.java");
            assertThat(finding.title()).isEqualTo("SQL injection vulnerability");
            assertThat(finding.source()).isEqualTo(ReviewFinding.Source.AI);
            assertThat(finding.lineNumber()).isEqualTo(10);
        });
        assertThat(result.findings()).anySatisfy(finding -> {
            assertThat(finding.filePath()).isEqualTo("SqlLookup.java");
            assertThat(finding.source()).isEqualTo(ReviewFinding.Source.STATIC_ANALYSIS);
            assertThat(finding.lineNumber()).isEqualTo(9);
        });
        assertThat(result.summaryText()).doesNotContain("Merged");
    }

    @Test
    void keepsDistinctSecurityDefectsAtTheSameLocation() {
        ReviewFinding sqlInjection = finding("src/Combined.java", 6, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "SQL injection risk",
                "Untrusted input is concatenated into a SQL query.", ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding credentialDisclosure = finding("src/Combined.java", 6, ReviewFinding.Severity.MEDIUM,
                ReviewFinding.Category.SECURITY, "Credential written to log",
                "A credential-like value is written to an audit log.", ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(sqlInjection), List.of(credentialDisclosure)));

        assertThat(result.findings()).hasSize(2);
        assertThat(result.findings()).extracting(ReviewFinding::source)
                .containsExactlyInAnyOrder(ReviewFinding.Source.STATIC_ANALYSIS, ReviewFinding.Source.AI);
    }

    @Test
    void doesNotSemanticallyMergeDifferentGroqReportsFromTheSameSource() {
        ReviewFinding first = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "SQL injection risk",
                "Email input is concatenated into a query.", ReviewFinding.Source.AI);
        ReviewFinding second = finding("src/SqlLookup.java", 9, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "Dynamic SQL query",
                "A separately constructed query also uses untrusted input.", ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(), List.of(first, second)));

        assertThat(result.findings()).hasSize(2);
        assertThat(result.summaryText()).doesNotContain("Merged");
    }

    @Test
    void calculatesScoresFromDocumentedSeverityWeightsAndCategories() {
        ReviewEngineResult result = service.evaluate(pipeline(List.of(
                finding("src/Security.java", 1, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "Injection", "Unsafe query.",
                        ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/Service.java", 2, ReviewFinding.Severity.HIGH,
                        ReviewFinding.Category.MAINTAINABILITY, "Complex method", "Too many branches.",
                        ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/View.java", 3, ReviewFinding.Severity.LOW,
                        ReviewFinding.Category.CODE_QUALITY, "Unused value", "Remove the unused value.",
                        ReviewFinding.Source.STATIC_ANALYSIS)), List.of()));

        assertThat(result.qualityScore()).isEqualTo(57);
        assertThat(result.securityScore()).isEqualTo(75);
        assertThat(result.maintainabilityScore()).isEqualTo(85);
        assertThat(result.overallScore()).isEqualTo(72);
    }

    @Test
    void retainsFindingsWithDifferentDescriptionsAtTheSameLocation() {
        ReviewFinding first = finding("src/Main.java", 3, ReviewFinding.Severity.MEDIUM,
                ReviewFinding.Category.CODE_QUALITY, "Review", "May return null.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding second = finding("src/Main.java", 3, ReviewFinding.Severity.MEDIUM,
                ReviewFinding.Category.CODE_QUALITY, "Review", "May throw unexpectedly.",
                ReviewFinding.Source.AI);

        ReviewEngineResult result = service.evaluate(pipeline(List.of(first), List.of(second)));

        assertThat(result.findings()).hasSize(2);
        assertThat(result.qualityScore()).isEqualTo(84);
        assertThat(result.summaryText()).doesNotContain("Merged");
    }

    @Test
    void producesStableResultsRegardlessOfProviderFindingOrder() {
        ReviewFinding first = finding("src/Z.java", 8, ReviewFinding.Severity.LOW,
                ReviewFinding.Category.CODE_QUALITY, "Z issue", "First.",
                ReviewFinding.Source.STATIC_ANALYSIS);
        ReviewFinding second = finding("src/A.java", 2, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "A issue", "Second.",
                ReviewFinding.Source.STATIC_ANALYSIS);

        ReviewEngineResult forward = service.evaluate(pipeline(List.of(first, second), List.of()));
        ReviewEngineResult reverse = service.evaluate(pipeline(List.of(second, first), List.of()));

        assertThat(reverse).isEqualTo(forward);
        assertThat(forward.findings()).extracting(ReviewFinding::filePath)
                .containsExactly("src/A.java", "src/Z.java");
        assertThat(forward.summaryText()).contains("Highest reported risk: [HIGH / SECURITY] src/A.java:2");
    }

    @Test
    void givesPerfectScoresAndAnExplicitSummaryForAnEmptyReview() {
        ReviewEngineResult result = service.evaluate(pipeline(List.of(), List.of()));
        ReviewEngineResult emptyPullRequest = service.evaluate(
                new ReviewPipelineResult(List.of(), List.of(), List.of()));

        assertThat(result.findings()).isEmpty();
        assertThat(result.overallScore()).isEqualTo(100);
        assertThat(result.qualityScore()).isEqualTo(100);
        assertThat(result.securityScore()).isEqualTo(100);
        assertThat(result.maintainabilityScore()).isEqualTo(100);
        assertThat(result.summaryText()).contains("No actionable findings were reported")
                .contains("not proof that the code is defect-free");
        assertThat(result.risksText()).contains("No actionable findings were reported")
                .contains("not proof that the code is defect-free");
        assertThat(emptyPullRequest.summaryText()).contains("across 0 changed file(s)");
    }

    @Test
    void reportsWhenAChangedFileHasNoPatchForEitherAnalyzer() {
        ReviewPipelineResult pipeline = new ReviewPipelineResult(
                List.of(new ChangedFile("src/Binary.bin", "modified", 0, 0, null, null),
                        new ChangedFile("src/Removed.java", "removed", 0, 8, null, null)),
                List.of(),
                List.of());

        ReviewEngineResult result = service.evaluate(pipeline);

        assertThat(result.summaryText()).contains("No actionable findings were reported")
                .contains("Analysis coverage is partial")
                .contains("1 removed file(s) were not source-analyzed")
                .contains("1 file(s) had no patch for either analyzer");
        assertThat(result.risksText()).contains("Analysis coverage is partial");
        assertThat(result.overallScore()).isEqualTo(100);
    }

    @Test
    void reportsWhenSemgrepCouldNotRetrieveSourceForAChangedFile() {
        ReviewPipelineResult pipeline = new ReviewPipelineResult(
                List.of(new ChangedFile("src/Large.java", "modified", 1, 0,
                        "@@ -1 +1,2 @@\n context\n+changed", null)),
                List.of(),
                List.of());

        ReviewEngineResult result = service.evaluate(pipeline);

        assertThat(result.summaryText()).contains("Analysis coverage is partial")
                .contains("Semgrep source analysis was skipped for 1 file(s) without retrievable source");
    }

    @Test
    void capsPenaltiesAtZeroAndInfoFindingsDoNotReduceScores() {
        List<ReviewFinding> findings = List.of(
                finding("src/A.java", 1, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "A", "A.", ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/B.java", 1, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "B", "B.", ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/C.java", 1, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "C", "C.", ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/D.java", 1, ReviewFinding.Severity.CRITICAL,
                        ReviewFinding.Category.SECURITY, "D", "D.", ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/E.java", 1, ReviewFinding.Severity.HIGH,
                        ReviewFinding.Category.SECURITY, "E", "E.", ReviewFinding.Source.STATIC_ANALYSIS),
                finding("src/F.java", 1, ReviewFinding.Severity.INFO,
                        ReviewFinding.Category.MAINTAINABILITY, "F", "F.", ReviewFinding.Source.STATIC_ANALYSIS));

        ReviewEngineResult result = service.evaluate(pipeline(findings, List.of()));

        assertThat(result.qualityScore()).isZero();
        assertThat(result.securityScore()).isZero();
        assertThat(result.maintainabilityScore()).isEqualTo(100);
    }

    @Test
    void rejectsInvalidFindingsInsteadOfDroppingThem() {
        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(finding(
                "../outside.java", 1, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "Issue", "Description.",
                ReviewFinding.Source.STATIC_ANALYSIS)), List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding path");

        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(), List.of(finding(
                "src/Main.java", 0, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "Issue", "Description.", ReviewFinding.Source.AI)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding");

        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(finding(
                "src/Main.java", 1, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, " ", "Description.",
                ReviewFinding.Source.STATIC_ANALYSIS)), List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding");

        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(finding(
                "src/Main.java", 1, ReviewFinding.Severity.HIGH,
                ReviewFinding.Category.SECURITY, "Issue", "Description.",
                ReviewFinding.Source.AI)), List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding");

        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(finding(
                "src/Main.java", 1, null, ReviewFinding.Category.SECURITY,
                "Issue", "Description.", ReviewFinding.Source.STATIC_ANALYSIS)), List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding");

        assertThatThrownBy(() -> service.evaluate(pipeline(List.of(finding(
                "src/Main.java", 1, ReviewFinding.Severity.HIGH, null,
                "Issue", "Description.", ReviewFinding.Source.STATIC_ANALYSIS)), List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid finding");
    }

    @Test
    void marksOnlyNewSideLinesPresentInTheReviewedDiffAsInlineEligible() {
        String patch = "@@ -10,3 +10,4 @@\n context\n-deleted\n+added\n next context\n";
        ReviewPipelineResult pipeline = new ReviewPipelineResult(
                "a".repeat(40),
                List.of(new ChangedFile("src/Main.java", "modified", 1, 1, patch, "source"),
                        new ChangedFile("src/Removed.java", "removed", 0, 2,
                                "@@ -1,2 +0,0 @@\n-deleted", null),
                        new ChangedFile("src/Renamed.java", "renamed", 1, 1,
                                "@@ -1 +1 @@\n-old\n+new", "source")),
                List.of(finding("src/Main.java", 10, ReviewFinding.Severity.LOW,
                                ReviewFinding.Category.CODE_QUALITY, "Context", "Context line.",
                                ReviewFinding.Source.STATIC_ANALYSIS),
                        finding("src/Main.java", 11, ReviewFinding.Severity.HIGH,
                                ReviewFinding.Category.SECURITY, "Added", "Added line.",
                                ReviewFinding.Source.STATIC_ANALYSIS),
                        finding("src/Main.java", 12, ReviewFinding.Severity.MEDIUM,
                                ReviewFinding.Category.MAINTAINABILITY, "Context", "Following context.",
                                ReviewFinding.Source.STATIC_ANALYSIS),
                        finding("src/Removed.java", 1, ReviewFinding.Severity.HIGH,
                                ReviewFinding.Category.SECURITY, "Deleted", "Deleted file.",
                                ReviewFinding.Source.STATIC_ANALYSIS),
                        finding("src/Main.java", 99, ReviewFinding.Severity.HIGH,
                                ReviewFinding.Category.SECURITY, "Outside", "Outside diff.",
                                ReviewFinding.Source.STATIC_ANALYSIS),
                        finding("src/Renamed.java", 1, ReviewFinding.Severity.LOW,
                                ReviewFinding.Category.CODE_QUALITY, "Rename", "Renamed file line.",
                                ReviewFinding.Source.STATIC_ANALYSIS)), List.of());

        ReviewEngineResult result = service.evaluate(pipeline);

        assertThat(result.reviewedHeadSha()).isEqualTo("a".repeat(40));
        assertThat(result.changedFileCount()).isEqualTo(3);
        assertThat(result.inlineLocations()).containsExactlyInAnyOrder(
                new ReviewEngineResult.FindingLocation("src/Main.java", 10),
                new ReviewEngineResult.FindingLocation("src/Main.java", 11),
                new ReviewEngineResult.FindingLocation("src/Main.java", 12),
                new ReviewEngineResult.FindingLocation("src/Renamed.java", 1));
        assertThat(result.findings().stream().filter(finding -> finding.filePath().equals("src/Removed.java")))
                .noneMatch(result::hasInlineLocation);
    }

    private ReviewPipelineResult pipeline(List<ReviewFinding> staticFindings, List<ReviewFinding> aiFindings) {
        return new ReviewPipelineResult(
                List.of(new ChangedFile("src/Main.java", "modified", 1, 0, "patch", "source")),
                staticFindings,
                aiFindings);
    }

    private ReviewFinding finding(
            String path,
            Integer line,
            ReviewFinding.Severity severity,
            ReviewFinding.Category category,
            String title,
            String description,
            ReviewFinding.Source source) {
        return new ReviewFinding(path, line, severity, title, description, source, category);
    }
}
