package com.prince.codereview.review;

public record ReviewFinding(
        String filePath,
        Integer lineNumber,
        Severity severity,
        String title,
        String description,
        Source source,
        Category category) {

    public ReviewFinding(
            String filePath,
            Integer lineNumber,
            Severity severity,
            String title,
            String description,
            Source source) {
        this(filePath, lineNumber, severity, title, description, source, Category.CODE_QUALITY);
    }

    public enum Severity {
        CRITICAL,
        HIGH,
        MEDIUM,
        LOW,
        INFO
    }

    public enum Source {
        STATIC_ANALYSIS,
        AI,
        BOTH
    }

    public enum Category {
        SECURITY,
        CODE_QUALITY,
        MAINTAINABILITY
    }
}
