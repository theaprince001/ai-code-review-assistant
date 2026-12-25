import java.util.ArrayList;
import java.util.List;

class RequestRegistry {
    private final List<String> requests = new ArrayList<>();

    void add(String requestId) {
        if (!requests.contains(requestId)) {
            requests.add(requestId);
        }
    }
}
