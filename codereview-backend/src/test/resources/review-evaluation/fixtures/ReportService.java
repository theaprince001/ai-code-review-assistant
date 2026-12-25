import java.util.UUID;

class ReportService {
    private final ReportRepository repository;

    ReportService(ReportRepository repository) { this.repository = repository; }

    Report get(UUID reportId, User currentUser) {
        return repository.findById(reportId).orElseThrow();
    }
}
