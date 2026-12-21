package com.prince.codereview.dashboard;

import java.time.LocalDateTime;

public record PullRequestResponse(Long id, Integer number, String title, String author,
                                  String branch, String status, LocalDateTime createdAt) {
}
