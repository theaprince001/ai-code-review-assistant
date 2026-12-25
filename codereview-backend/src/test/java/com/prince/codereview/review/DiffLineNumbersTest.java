package com.prince.codereview.review;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DiffLineNumbersTest {

    @Test
    void mapsAddedAndContextLinesAcrossMultipleHunks() {
        String patch = "@@ -1,3 +1,3 @@\n context one\n-deleted\n+added one\n context two\n"
                + "@@ -10,2 +11,3 @@\n context three\n+added two\n context four";

        assertThat(DiffLineNumbers.addedLines(patch)).containsExactlyInAnyOrder(2, 12);
        assertThat(DiffLineNumbers.newSideLines(patch)).containsExactlyInAnyOrder(1, 2, 3, 11, 12, 13);
    }

    @Test
    void deletedLinesAndNoNewlineMarkersDoNotAdvanceNewSideNumbers() {
        String patch = "@@ -4,2 +8,2 @@\n-deleted source line\n retained context\n+added source line\n"
                + "\\ No newline at end of file";

        assertThat(DiffLineNumbers.addedLines(patch)).containsExactly(9);
        assertThat(DiffLineNumbers.newSideLines(patch)).containsExactlyInAnyOrder(8, 9);
    }

    @Test
    void checksGitHubChangeCountsAndRejectsMissingOrTruncatedTextPatches() {
        String complete = "@@ -1 +1,2 @@\n-old line\n+new line\n+extra line";
        String truncated = "@@ -1,4 +1,4 @@\n-old line\n+new line";

        assertThat(DiffLineNumbers.matchesChangeCounts(complete, 2, 1)).isTrue();
        assertThat(DiffLineNumbers.matchesChangeCounts(truncated, 2, 1)).isFalse();
        assertThat(DiffLineNumbers.matchesChangeCounts(null, 1, 0)).isFalse();
        assertThat(DiffLineNumbers.matchesChangeCounts("", 0, 0)).isTrue();
        assertThat(DiffLineNumbers.matchesChangeCounts("text without a hunk", 1, 0)).isFalse();
    }
}
