package com.prince.codereview.review;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DiffLineNumbers {

    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*$");

    private DiffLineNumbers() {
    }

    static Set<Integer> addedLines(String patch) {
        return lines(patch, true);
    }

    static Set<Integer> newSideLines(String patch) {
        return lines(patch, false);
    }

    static boolean matchesChangeCounts(String patch, int expectedAdditions, int expectedDeletions) {
        if (patch == null || patch.isBlank()) {
            return expectedAdditions == 0 && expectedDeletions == 0;
        }

        int additions = 0;
        int deletions = 0;
        boolean inHunk = false;
        for (String patchLine : patch.split("\\R")) {
            if (HUNK_HEADER.matcher(patchLine).matches()) {
                inHunk = true;
            } else if (patchLine.startsWith("@@")) {
                inHunk = false;
            } else if (inHunk && patchLine.startsWith("+")) {
                additions++;
            } else if (inHunk && patchLine.startsWith("-")) {
                deletions++;
            } else if (inHunk && !patchLine.startsWith(" ") && !patchLine.startsWith("\\")) {
                inHunk = false;
            }
        }
        return additions == expectedAdditions && deletions == expectedDeletions;
    }

    private static Set<Integer> lines(String patch, boolean additionsOnly) {
        Set<Integer> lineNumbers = new LinkedHashSet<>();
        int newLine = -1;
        for (String patchLine : patch.split("\\R")) {
            Matcher hunk = HUNK_HEADER.matcher(patchLine);
            if (hunk.matches()) {
                try {
                    newLine = Integer.parseInt(hunk.group(1));
                } catch (NumberFormatException invalidLineRange) {
                    newLine = -1;
                }
            } else if (newLine > 0 && patchLine.startsWith("+")) {
                lineNumbers.add(newLine);
                newLine = increment(newLine);
            } else if (newLine > 0 && patchLine.startsWith(" ")) {
                if (!additionsOnly) {
                    lineNumbers.add(newLine);
                }
                newLine = increment(newLine);
            } else if (newLine > 0 && patchLine.startsWith("\\")) {
                // The no-newline marker does not correspond to a source line.
            } else if (newLine > 0 && patchLine.startsWith("-")) {
                // Deleted lines exist only on the old side of the diff.
            } else if (newLine > 0) {
                newLine = -1;
            }
        }
        return Set.copyOf(lineNumbers);
    }

    private static int increment(int line) {
        return line == Integer.MAX_VALUE ? -1 : line + 1;
    }
}
