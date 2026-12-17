package com.prince.codereview.review;

public record ReviewFinding(
        String filePath,
        Integer lineNumber,
        Severity severity,
        String title,
        String description,
        Source source) {

    public enum Severity {
        CRITICAL,
        HIGH,
        MEDIUM,
        LOW,
        INFO
    }

    public enum Source {
        STATIC_ANALYSIS,
        AI
    }
}
