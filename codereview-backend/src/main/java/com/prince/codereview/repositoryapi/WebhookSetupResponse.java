package com.prince.codereview.repositoryapi;

import java.util.List;

public record WebhookSetupResponse(
        String url,
        List<String> events,
        List<String> actions,
        boolean secretConfigured) {
}
