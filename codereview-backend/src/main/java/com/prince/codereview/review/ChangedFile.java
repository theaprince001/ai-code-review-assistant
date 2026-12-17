package com.prince.codereview.review;

public record ChangedFile(
        String path,
        String status,
        int additions,
        int deletions,
        String patch,
        String sourceContent) {

    public boolean hasPatch() {
        return patch != null && !patch.isBlank();
    }

    public boolean hasSourceContent() {
        return sourceContent != null;
    }
}
